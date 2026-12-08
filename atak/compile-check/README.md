# ATAK plugin compile check

`scripts/atak-compile-check.sh` compiles the plugin's Java (and the core) with `javac` against Android's
`android.jar` and these stand-ins for the ATAK and usb-serial-for-android classes it uses, with the signatures
of ATAK-CIV's sources. CI runs it on every push, so the plugin's own code is checked even when the ATAK SDK
isn't available to the build. It is not a build of the plugin: that needs the SDK (README, "Building").
