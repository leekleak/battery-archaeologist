<div align="center">
  <img src="branding/icon.svg" width="160" alt="Battery Archaeologist icon"/>
  <br>
  <h1>Battery Archaeologist</h1> 
  <h3>Battery usage analyzer</h3>
</div>

> [!WARNING]
> This project is largely LLM written and while the code has been manually reviewed to not be absolute garbage, your mileage may vary.

## What is this?
This app was made as a local, on-device port of the abandoned Google project "Battery Historian". While the original project has been maintained by some forks, the core process of having to manually extract the battery data, run a docker container on your desktop and manually import the data is just way too obtuse and clunky when it can all be done locally with Shizuku.

Continuous tracking samples battery stats every minute and stitches per-app usage across Android's automatic stats resets, so a full day can be captured even when the system clears its counters. Pinned apps can be plotted as cumulative or per-minute battery use over the session. See [docs/continuous-tracking.md](docs/continuous-tracking.md).

## License
[GNU GPL v3](https://www.gnu.org/licenses/gpl-3.0.html)
