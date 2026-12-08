# TAKX API stand-ins

TAKX's plugin API (its `Platform` module) is open source at
[TAK-Product-Center/TAKX](https://github.com/TAK-Product-Center/TAKX), but building it needs TAK.gov's Artifactory.
The plugin compiles against these stand-ins instead: the few API types it uses, with the same packages, names
and signatures, and nothing else. Java links by name and signature, so the plugin runs against the real classes
in TAKX. They are compile-only and never packaged.

`scripts/check-takx-stubs.py` compares every type, method, enum constant and annotation element here with the
real TAKX source; CI runs it against each TAKX release branch it checks, so a stand-in that doesn't match the
real API fails the build.
