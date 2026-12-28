# Eye Inside Next · StrongholdTrainer

This fork of [StrongholdTrainer](https://github.com/mjtb49/StrongholdTrainer) contains the Fabric 1.16.1 client for [Eye Inside Next](https://github.com/ClearColdWater/Eye-Inside-Next). It tracks routes and practice times and displays Eye Belief door probabilities.

## Installation

Use one [platform JAR from the parent project](https://github.com/ClearColdWater/Eye-Inside-Next/releases) with Java 17 or later. Remove other JARs using the same Fabric ID, `stronghold-trainer`. The game can load a world while the offline installer prepares the backend. Apple Silicon runs Eye Inside without the optional TensorFlow Native pipeline.

## Development

See [the fork notes](FORK.md) for the Gradle build and local bridge. The parent project builds the C++ cores and adds the portable Python runtime to the remapped JAR.

## Contributing
Contributors to the project are welcome!
### Feedback
You can give feedback/feature suggestions by opening an issue, or suggesting in the discord.
### Issues
If you experience a crash or discover a bug, feel free to open an issue. When you open an issue, follow these guidelines:
- Include your crash reports and/or logs. Failing that, a description of what you were doing before the error will suffice.
- Include your system and Java installation information, available on the F3 screen.
- Be sure to include a detailed description of the issue, as well as reproduction steps.
### Code contributions
If you have a new feature or a bugfix, feel free to open a pull request. Make sure to include a detailed description of exactly what you are changing and if you are
fixing an issue, what was causing the issue if it was unknown. If your PR closes an issue, make sure one of your commits has "Closes #<issue_number>" in its message.
