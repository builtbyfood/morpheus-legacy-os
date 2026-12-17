# Building and contributing

## Build

Requirements: **JDK 17** (the Groovy 3 toolchain fails on JDK 21) and internet access to Maven Central and the Gradle plugin portal. The Gradle wrapper is in the repository.

```bash
cd plugin
./gradlew shadowJar            # Windows: gradlew.bat shadowJar
ls build/libs/                 # legacy-os-lab-<version>-all.jar
```

Upload the `-all.jar` (the shadow jar) to Morpheus, not the plain jar.

Versions used (`plugin/gradle.properties`):

| Property | Value | Why |
|---|---|---|
| `morphPluginApiVersion` | 1.3.3 | Loads on Morpheus 9.0.x and 9.1.2 |
| `morphPluginGradleVersion` | 1.3.0 | Matches the API version |
| `groovyVersion` | 3.0.13 | Compile-only; Morpheus provides Groovy at run time |
| Java target | 11 | `sourceCompatibility` / `targetCompatibility` in `build.gradle` |

## Versioning

The version lives in two places. Bump both:

1. `plugin/build.gradle`: `version = 'x.y.z'` (goes into the jar name and the `Plugin-Version` manifest entry Morpheus shows).
2. `LegacyOsLabPlugin.groovy`: `static final String VERSION = 'x.y.z'` (shown in the page header).

The helper has its own `VERSION` in `legacy-os-overlayd.py`. Bump it whenever the helper changes; the Host Helper tab compares each host's installed version with the bundled one.

Add an entry to [CHANGELOG.md](../CHANGELOG.md).

## Repository layout

```
plugin/                         Gradle project for the Morpheus plugin
  src/main/groovy/...           plugin code (see how-it-works.md#source-layout)
  src/main/resources/legacy-os-lab/
    profiles.json               the profile catalog
    host/legacy-os-overlayd.py  the host helper the plugin deploys
docs/                           documentation (profiles.md and virtio-matrix.md are generated)
tools/
  gen-profile-docs.py           regenerates docs/profiles.md and docs/virtio-matrix.md
  fetch-free-media.sh           downloads a few free OS images into a media folder
```

## Adding or changing a profile

Profiles live in `plugin/src/main/resources/legacy-os-lab/profiles.json`. `defaults.native` and `defaults.overlay` are merged under every profile.

```json
{
  "id": "example-os",
  "name": "Example OS 1.0 to 2.0",
  "family": "Other free",
  "media": "free",
  "mediaUrl": "https://example.org/download",
  "mediaNote": "Optional: anything special about the media.",
  "osType": "other.32",
  "requires": "msdos-622",
  "native": {"memoryMB": 256, "diskGB": 4, "nicType": "rtl8139", "rootBus": "ide", "machineType": "i440fx", "uefi": false, "cores": 1},
  "overlay": {"cpuModel": "pentium3", "nicModel": "pcnet", "videoModel": "cirrus", "soundModel": "sb16", "vcpus": 1},
  "install": "Short recipe shown in the catalog and the Provision tab.",
  "console": "Optional console hint, for example serial COM1.",
  "status": "measured",
  "measured": "YYYY-MM-DD Morpheus x.y.z, QEMU x.y: what you saw.",
  "virtio": {"state": "none", "version": "", "detail": "Why or what was measured."}
}
```

| Field | Values |
|---|---|
| `media` | `free` (link the official download in `mediaUrl`) or `byo` (bring your own). Never link unofficial copies of commercial software. |
| `osType` | A Morpheus OS type code (`other.32`, `other.64`, `windows`, `windows.server.2003`, `windows.server.2008`). Used for the Provision default and Media imports. |
| `native.rootBus` | `ide` or `sata` |
| `native.nicType` | `rtl8139` or `e1000` (the cards Morpheus can create) |
| `native.bootFrom` | `disk` when the profile boots a qcow2/vmdk/vhd image as its root volume |
| `native.waitForMorpheus` | `false` for agentless guests that never leave "waiting for network" |
| `overlay.*` | Any key from [host-helper.md](host-helper.md#overlay-keys) |
| `status` | `measured`, `partial`, `broken`, `untested` |
| `virtio.state` | `works`, `partial`, `none`, `untested` |

Rules of thumb that held across the lab:

- Start from the closest existing profile and change one thing at a time.
- Keep `diskIo: "threads"` for anything that boots through the BIOS.
- Try `vcpus: 1` early for anything older than about 2000.
- Prefer an older `cpuModel` over masking flags; mask flags when a specific model is still too new.
- Write what you measured, with the date and versions, in `measured`. Say what failed too.

Then:

```bash
python3 -m json.tool plugin/src/main/resources/legacy-os-lab/profiles.json > /dev/null   # valid JSON
python3 tools/gen-profile-docs.py                                                       # refresh docs
```

## Changing the helper

`legacy-os-overlayd.py` must stay a single file with only the Python standard library and `libvirt`. Keep the safety rules: touch only domains with an overlay, change only what a key names, make no define when nothing changes, never raise out of `reconcile`. Test with `--apply <uuid>` on a scratch VM and check the status JSON before deploying with the Host Helper tab.

## Testing a build

There is no automated test suite against a live appliance in this repository. Before a release:

1. Upload the jar to a test appliance and open the page: the header shows the new version and "connected as".
2. Host Helper: install on all hosts, all `active` with the bundled version.
3. Provision FreeDOS and one profile that uses `cpuModel` plus `vcpus` (for example `winnt4` or `qnx`); check the job log lists the overlay changes.
4. Reconfigure one of them in Morpheus (memory change), then confirm in Lab VMs that the overlay is still applied.
5. Floppy: set a raw image with boot ticked, power cycle, swap to a second image live.
