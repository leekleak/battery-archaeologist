# Continuous tracking

Continuous tracking samples `batterystats` once a minute and keeps a single,
live report for the whole session. It exists because Android may reset battery
stats automatically (for example after a full charge), which otherwise makes a
full-day reading impossible, and because ordinary snapshots aggregate app usage
over the whole period with no time dimension.

## Session lifecycle

- Starting from the reports home pushes `ContinuousTrackingService` into the
  foreground. The service owns the sampling loop; the app can be backgrounded.
- The first sample is a **baseline** and contributes no usage. Every following
  sample stores only the app counters that changed.
- The active session is a normal entry in the reports list. Opening it uses the
  regular viewer; its report is reloaded once per sample while it is visible.
- Stopping marks the session ended. If the process is killed, `START_STICKY`
  resumes it; if the service cannot restart, the home card shows an
  **Interrupted** state with Resume / Finish actions.
- There is no boot auto-start in v1. A session that survives a reboot remains
  marked active and is shown as interrupted on the next app start.

## Sampling command

Per-minute samples use:

```bash
dumpsys batterystats --checkin
```

This is the checkin format **without** the `9,h,...` history. The app/system
sections contain everything needed for app counters, capacity and
`System.Battery.start_clock_time_msec`. The existing manual capture path still
uses `dumpsys batterystats -c`, which includes history for the Timeline.

Using the lighter form avoids pushing a growing history dump through Shizuku
every minute. The absence of history markers is fine: reset detection uses the
start clock and the **stable CPU counters**, not the heuristic power estimate.

## Reset detection

`computed_power_mah` is a heuristic. It fluctuates downwards during normal use;
on a 54-minute device capture, 542 of 3,289 power comparisons decreased, with
up to 66 apps dropping in one normal sample. Those are corrections, not resets.

Stable counters tell a different story:

- CPU user/system and foreground/wakeup counters were monotonic across every
  normal sample.
- In a session that really reset, 119 apps had CPU decreases in the reset
  sample while zero did in normal samples.

A reset is therefore recognised by:

1. `start_clock_time_msec` changed;
2. reset-history markers changed (when a full `-c` capture is parsed);
3. otherwise, a majority of apps with CPU data had CPU user/system decreases,
   or the aggregate CPU total fell below half.

Power decreases never count as reset signals. Android resets battery stats
globally; stable counters also catch OEM resets that do not update the start
clock.

## Stitching algorithm

For every app and every counter field:

```text
first sample:
    baseline[app][field] = current
    delta = 0

later sample:
    if current is missing:       delta = 0, keep previous
    else if current >= previous: delta = current - previous
    else if globalReset:         delta = current  (usage since reset)
    else if appReset:            delta = current  (stable counter reset)
    else if power:               delta = current - previous  (correction)
    else:                        delta = current
```

The signed power correction is important: a heuristic drop reduces the running
total instead of adding the whole counter again. Totals can dip slightly at a
correction; charts show this. A real reset still preserves pre-reset usage.

At most one sample interval of usage can be lost exactly at the reset instant,
because the system erases the counters before the next sample. Usage after the
reset is always counted.

Missing fields are **carried forward**, never treated as zero. This matters for
apps whose `power_use_item` is occasionally absent; converting that to zero
would fabricate a reset and double-count the next value.

## First-seen apps

An app that appears after the session baseline is counted when the battery
stats period began at or near the session start (within five minutes). In that
case its counter is session usage. If the stats period predates the session,
the first value is treated as a baseline so pre-session usage is not invented.

New log records store `start_clock_time_msec` so this decision is exact even
after a reset. For old v1 logs with no reset, the session store uses
`last-counters.tsv` as a fallback; old logs with a reset remain conservative.

## Storage

Sessions live under the same reports directory:

```text
files/reports/<yyyyMMdd-HHmmss>-continuous/
    session.properties     schema, start/end, interval, counts, active, error
    samples.tsv            append-only records
    last-counters.tsv      cumulative counters for crash-safe resume
    latest-checkin.txt     latest raw sample for the Raw sheet
    summary.csv            generated app totals + reset timestamps for share
```

`session.properties` and `last-counters.tsv` are replaced atomically.
`samples.tsv` is append-only and tolerant of a truncated final line.

Each record stores **current cumulative counters for apps that changed**, not
interval deltas. Deltas are recomputed on load by replaying records. If the
process dies between two writes, the next record's counters still span the gap,
so no usage is lost. A partially written app row is ignored; the next record
includes the changed value again.

The log header is v2; v2 record headers append the stats start clock as a ninth
field. The decoder accepts both v1 (eight fields) and v2 records, so upgrading
does not invalidate existing sessions. New records appended to a v1 session mix
both forms safely.

A day of delta-only records is typically a few MB at most. V1 caps a session at
7 days / 250 MB and stops gracefully.

## Reports and charts

`ReportRepository.load()` branches on the session directory and builds a normal
`ReportData`:

- `apps` / `power`: stitched session totals, using the latest raw app metadata.
- `snapshot` / `checkin`: parsed from `latest-checkin.txt` for capacity/system
  details.
- `history`: synthesized `HistoryResult` with:
  - one Battery Level point per sample;
  - charging intervals;
  - Reset marker entries.
- `continuous`: the decoded `ContinuousLog` for live status and the chart.

The synthetic history means the existing Timeline tab works unchanged (battery
line, cursor, filter, reset markers). The Apps tab adds a “Plot pinned apps”
card. Its screen plots cumulative stitched mAh per pinned package, with an
optional per-minute view and vertical reset markers. Multiple UIDs for one
package are summed. Percentages are relative to one battery capacity and can
exceed 100% over a long session.

## Foreground service type

The service declares `specialUse`, not `dataSync`:

- Android 15+ limits `dataSync` foreground services to 6 hours per 24 hours.
  That cannot cover a full day.
- `specialUse` has no timeout and fits local, on-device sampling. The manifest
  property documents the use case. The app does not upload data.

Required declarations/permissions:

```xml
<uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_SPECIAL_USE" />
<uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
```

The notification is low-importance, ongoing, and has a Stop action. Denying the
notification permission blocks starting tracking so an active session is always
visible.

## Limitations

- Doze may delay samples; intervals are best-effort. Totals stay correct because
  counters are cumulative, but chart resolution can have gaps.
- Shizuku outages produce gap records; the session retries every minute.
- No boot auto-start.
- V1 stitches power, CPU, foreground and wakeups. Network, camera, audio and
  flashlight are hidden in continuous app details because they are not sampled.
- Reset instants between two samples can lose up to one interval of pre-reset
  usage.
