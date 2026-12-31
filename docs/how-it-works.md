# How it works

## The problem

Morpheus HVM builds every VM from its own model of a modern guest. On 9.1.2 a new HVM instance gets, among other things:

- a Skylake-class CPU, with `<vcpu current='N'>32</vcpu>` and a NUMA cell over CPUs 0 to 31 (the guest sees 32 CPU slots),
- Hyper-V enlightenments, an HPET timer and ACPI,
- the CD-ROM on SATA, whatever the root disk uses,
- standard VGA, AC97 sound and a USB tablet,
- disks with `io='io_uring'` and `cache='none'`,
- `<maxMemory>` set for memory hot-plug (about 30 GB).

An OS from 1985 to 2005 typically can't use any of that. DOS, Windows 9x/NT and OS/2 have no SATA or virtio driver, their NIC drivers know NE2000, PCnet or RTL8139, NT 4 crashes on newer CPU models, and old kernels hang when they see 32 CPUs. Worse, Morpheus regenerates the whole libvirt domain on some Reconfigures and power operations, so a hand edit with `virsh edit` is lost.

## Two layers

Legacy OS Lab splits each profile's hardware into what Morpheus can set and keep itself, and what has to be added on the host.

```mermaid
flowchart LR
  P[profiles.json<br/>profile] --> N[native<br/>Morpheus API]
  P --> O[overlay<br/>JSON on hosts]
  N --> I[HVM instance<br/>machine type, root bus, UEFI,<br/>NIC type, memory, disk]
  O --> D[legacy-os-overlayd<br/>on every host]
  I -- libvirt define --> X[(domain XML)]
  D -- adds overlay before the define,<br/>re-applies it on every DEFINED event --> X
```

| Layer | Set by | Survives Reconfigure | Examples |
|---|---|---|---|
| **native** | The plugin, through `POST /api/instances` | Yes, Morpheus owns it | `machineType` i440fx or q35, root volume on IDE (`controllerMountPoint -1:0:7:0`) or SATA (`-1:0:8:0`), `uefi`, NIC type rtl8139 (id 12) or e1000 (id 11), memory, disk, cores |
| **overlay** | The host helper, editing the libvirt definition | Yes, added before the define or re-applied in milliseconds after it | CPU model and masked flags, vCPU slots, NIC model (ne2k_pci, pcnet, tulip, ne2k_isa, e1000e), Cirrus video, Sound Blaster 16, CD-ROM on IDE, floppy drive, Hyper-V/HPET/ACPI off, disk I/O threads, CHS geometry, TCG accelerator, extra QEMU arguments |

Measured facts the native layer relies on (Morpheus 9.1.2.1):

- `config.machineType: "i440fx"` becomes `pc-i440fx-<qemu version>` and survives a rebuild.
- An IDE root disk is only possible through the volume's `controllerMountPoint` `-1:0:7:0` (controller type 7 = kvm-ide).
- `config.resourcePoolId` is required for an HVM provision, or Morpheus fails with a NullPointerException on the server group.
- `qemuArgs` in the Morpheus config is only emitted for `pc-q35-8*` machine types, so the plugin never relies on it.

## What happens when you press Provision

```mermaid
sequenceDiagram
  participant UI as Plugin page
  participant PL as Plugin (appliance)
  participant M as Morpheus API
  participant A as Morpheus agent on host
  participant H as legacy-os-overlayd
  UI->>PL: POST /plugin/legacyOsLab/api/provision
  PL->>M: POST /api/instances (native settings, plan, pool, host)
  M-->>PL: instance id
  PL-->>UI: job id (UI polls /api/jobs)
  loop every 5 s, up to 30 min
    PL->>M: GET /api/instances/{id}
  end
  PL->>M: PUT /api/instances/{id}/stop
  PL->>A: execution request: write overlay JSON on every host of the cluster
  PL->>A: execution request on owning host: legacy-os-overlayd --apply <uuid>
  A->>H: (same binary) rewrite the domain definition
  PL->>M: PUT /api/instances/{id}/start
  PL-->>UI: "running. Open the console to install."
```

1. **Validate.** Name (letters, digits, dashes, up to 63), cluster, host in that cluster, network, and for disk-boot profiles that the chosen image really is a disk image (qcow2, vmdk, vhd).
2. **Pick the plan.** The Legacy OS Lab plan if it exists, else `kvm-custom`, else another custom plan, else the smallest fixed plan that fits. With a custom plan the exact memory and cores are sent as `servicePlanOptions`.
3. **Create the instance** with the `mvm` instance type's "Single HVM" layout, the cluster's resource pool, the chosen host, no agent install, no backup, the profile's machine type, UEFI flag, root bus and NIC type. An ISO image is attached as a CD; a qcow2/vmdk/vhd image becomes the root volume.
4. **Wait** for Morpheus to report the instance `running` or `stopped`, then read the server's libvirt domain UUID and its host.
5. **Stop** the instance if it is running.
6. **Write the overlay** (`{"profile": ..., "instanceId": ..., <profile overlay>}`) to `/etc/legacy-os-lab/overlays/<uuid>.json` on **every host of the cluster**, so it is there wherever the VM later runs, and run `legacy-os-overlayd --apply <uuid>` on the owning host. The apply returns the list of changes it made.
7. **Start** the instance. The guest's first boot sees the legacy hardware.

### Guests without a Morpheus agent

Some guests (OpenVMS x86 is the measured case) never report a network address, so Morpheus keeps the instance in "provisioning / waiting for network" and never reaches `running`. Profiles with `native.waitForMorpheus: false` take a host-side path instead: the plugin waits until the libvirt domain exists on a host, powers it off there with `virsh destroy`, applies the overlay and starts it with `virsh start`. Morpheus may keep showing "waiting for network"; power such a VM off from the guest or with `virsh destroy` on its host.

## The host helper

`legacy-os-overlayd` is a single Python 3 file using the libvirt bindings. It runs as a systemd service on each HVM host and:

- at start-up, reconciles every defined domain that has an overlay file;
- registers for libvirt lifecycle events and, on every `DEFINED` event (Morpheus defining or redefining a VM), reads the domain's inactive XML, applies the overlay and defines it again;
- since 0.4.0, watches for the `<vm>.tmp.xml` that Morpheus writes for a rebuild and adds the overlay to it before Morpheus defines it, so a quick start does not boot stock hardware;
- only touches domains that have an overlay file, and only the elements the overlay names;
- does nothing when the overlay would change nothing, so its own define does not loop;
- leaves the domain as Morpheus defined it if anything fails, and logs the error.

A re-apply after a Morpheus rebuild was measured at about 32 ms. If the VM is running at that moment, the change applies at its next power off and on (`restartNeeded: true` in the status file).

See [host-helper.md](host-helper.md) for the overlay keys and commands.

## Everything on hosts goes through the Morpheus agent

The plugin never opens SSH. Every host action is a Morpheus **execution request** (`POST /api/execution-request/execute?serverId=<host>` with a shell script, then polling `GET /api/execution-request/<id>`). The agent runs the script as root and Morpheus records each request. This is used to:

- install or update the helper and read its status,
- write, read and remove overlay files and apply them,
- list media files on the datastore mount and serve one file for import,
- change the floppy disk of a running VM (`virsh change-media`),
- type text into a VM (`virsh send-key`),
- power a VM off and on for host-side provisioning.

A side effect: an execution request returns no output when a script runs longer than about 60 seconds, so the plugin keeps each host script short and polls.

## Media import from the NAS

Morpheus imports a virtual image from a URL. To import a file that only exists on the NAS, the plugin:

1. creates the virtual image record (`POST /api/virtual-images`, image type from the file extension, private visibility, the configured storage provider, UEFI flag from the Media tab),
2. on one host, links just that file into a random directory under `/run/legacy-media-share/<token>/` and starts a temporary `python3 -m http.server` systemd unit on a free port,
3. asks Morpheus to upload from `http://<host ip>:<port>/<token>/<file>`,
4. polls the image until it is `Active` or failed, then stops the unit and deletes the directory. The server stops after 30 minutes in any case.

Only the one file is reachable, under a random path, for the length of the import.

## Plugin routes

All routes are under `/plugin/legacyOsLab` and need the **admin-cm: Full** permission and a signed-in browser session. They return JSON.

| Route | Does |
|---|---|
| `/legacyOsLab` | The page |
| `/api/catalog` | Profiles (defaults merged), unsupported list, notes, plugin and helper versions, API identity |
| `/api/context` | HVM clusters and hosts, networks per cloud, groups, plans, user virtual images |
| `/api/provision` | Start a provision job |
| `/api/jobs` | Provision and import jobs with their logs |
| `/api/vms` | Every overlay on every host, with instance name, status, host and last apply |
| `/api/reapply` | Write and apply an instance's overlay again |
| `/api/forget` | Remove an instance's overlay from every host |
| `/api/floppy` | Insert, swap or eject the floppy image, optionally boot from it |
| `/api/typeText` | Send text as key presses to a running VM |
| `/api/hosts` | Helper version, service state and overlay count per host |
| `/api/installHelper` | Install or update the helper on one host or all |
| `/api/mediaHosts` | Which hosts can see the media and image folders |
| `/api/nasList` | ISO, floppy and disk files on the media datastore |
| `/api/importNas` | Import one NAS file as a virtual image |
| `/api/importUrl` | Import a URL as a virtual image |
| `/api/setup` | Setup checklist status |
| `/api/createPlan` | Create the Legacy OS Lab service plan |
| `/api/diag` | Plugin, helper and credential diagnostics |

## Source layout

| File | Role |
|---|---|
| `LegacyOsLabPlugin.groovy` | Plugin entry point, settings form, wiring |
| `LegacyOsLabController.groovy` | Routes above |
| `Page.groovy` | The single-page UI (HTML, CSS and JavaScript) |
| `LabService.groovy` | Provisioning, overlays, Lab VMs, floppy, typing, helper install, media |
| `HostRunner.groovy` | Agent execution requests |
| `MorpheusApi.groovy` | REST client with automatic token refresh |
| `TokenSource.groovy` | Bearer token from the Trust credential (API key or OAuth password grant) |
| `Catalog.groovy` | Loads `profiles.json` and merges the defaults into each profile |
| `resources/legacy-os-lab/profiles.json` | The profile catalog |
| `resources/legacy-os-lab/host/legacy-os-overlayd.py` | The host helper the plugin deploys |
