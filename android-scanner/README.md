# Light Wars AR — Native Scanner V2.0

This folder is the start of the native Android/ARCore scanner track. The existing GitHub Pages game at the repository root is intentionally unchanged.

## Current checkpoint

- Android Gradle project scaffold.
- ARCore dependency and camera permission declaration.
- Runtime ARCore support check.
- Runtime check for ARCore automatic depth support.
- Configuration for horizontal and vertical plane finding.
- Initial scan-data JSON format and confidence-filtered point-cloud sampling routine.

## Not complete yet

This is **not a working room scanner APK yet**. The current activity does not include the ARCore OpenGL camera-background/render loop, so it does not continuously call `Session.update()`; the capture routine is a foundation for that renderer and is not currently fed live frames. It also does not yet fuse multiple frames into a mesh, estimate room coverage, identify doors/windows, or provide a rotatable house preview.

## Next implementation steps

1. Add the ARCore OpenGL renderer and live camera background.
2. Feed each tracked frame into the point-cloud sampler and plane tracker.
3. Transform samples into a stable room coordinate frame; merge duplicates and reject low-confidence points.
4. Build scan coverage and quality feedback.
5. Reconstruct walls/floor/ceiling, then suggest doors/windows for user confirmation.
6. Save and reload a rotatable room model.

## Build

Open this folder in Android Studio with Android Gradle Plugin 8.7.3 and JDK 17. Resolve dependencies, then build the `:app` debug variant. The app requires an ARCore-supported Android device and camera permission. Depth is optional and is checked at runtime.
