# Legacy OS Lab for HPE Morpheus HVM

Run old x86 operating systems (DOS, Windows 3.x to Server 2003, NT, OS/2 and eComStation, NetWare, AT&T SVR4, SCO, Solaris x86, BeOS, OPENSTEP, QNX, OpenVMS x86 and more) as ordinary HPE Morpheus HVM instances.

Legacy OS Lab is a Morpheus UI plugin plus a small helper service on each HVM host. The plugin provisions a normal HVM instance through the Morpheus API, then gives it the hardware an old OS expects: an IDE disk and CD-ROM, a period network card (NE2000, PCnet, Tulip, RTL8139, ISA NE2000), Cirrus or VGA video, a Sound Blaster 16, a floppy drive, an old CPU model with modern flags masked, and a single vCPU slot. The helper keeps that hardware in place every time Morpheus rebuilds the VM's definition.

![Catalog tab](docs/images/tab-catalog.png)

| | |
|---|---|
| ![Windows ME](docs/images/os-winme.png) | ![eComStation 2.1](docs/images/os-ecs21.png) |
| Windows ME | eComStation 2.1 |
| ![Syllable Desktop 0.6.7](docs/images/os-syllable.png) | ![NetWare 3.12 MONITOR](docs/images/os-netware312.png) |
| Syllable Desktop 0.6.7 | NetWare 3.12 |
| ![Windows Server 2003 R2](docs/images/os-win2003r2.png) | ![AtheOS 0.3.7](docs/images/os-atheos.png) |
| Windows Server 2003 R2 | AtheOS 0.3.7 |

## What you get

- **A catalog of 36 hardware profiles**, one per OS family, each with an install recipe that was worked out and measured in a real lab. See [docs/profiles.md](docs/profiles.md).
- **A provision wizard** that builds the VM with the right native Morpheus settings (i440fx or q35, IDE or SATA root, BIOS or UEFI, NIC type, tiny memory sizes) and then applies the hardware overlay before the OS first boots.
- **A host helper** (`legacy-os-overlayd`) that adds the overlay to Morpheus's new VM definition before it is applied, and re-applies it in about 30 ms if that was not possible. It is installed and updated through the Morpheus agent, never SSH.
- **Lab VM tools**: re-apply or remove an overlay, swap floppy disks live, and type text (product keys, commands) into the VM's keyboard.
- **Media import**: register ISO, floppy and disk images you own as Morpheus virtual images, from a NAS datastore or a URL. The plugin never ships or downloads an operating system for you.
- **VirtIO results** per OS, with the driver release that worked, shown in the catalog. See [docs/virtio.md](docs/virtio.md).

## Status at a glance

37 profiles. 36 boot and install in the lab, 1 is broken (Visopsys 0.74). Some families have versions that still fail inside a working profile (for example Solaris 2.6 to 8, OS/2 Warp 4 diskette 2, NetWare 6.5); each profile's page says exactly which versions were measured. Full list: [docs/profiles.md](docs/profiles.md).

| Family | Profiles |
|---|---|
| DOS | FreeDOS, MS-DOS 6.22 / PC DOS 7 / DR-DOS 7 |
| Windows | 3.1 / WfW 3.11, 95, 98 / 98 SE, ME, NT 3.51, NT 4.0, 2000, XP, Server 2003 / R2, Vista / 7 / 2008 |
| OS/2 | Warp 3 / Warp 4, ArcaOS 5 / eComStation 2 |
| NetWare | 3.12, 4.11 to 6.5 |
| Unix | AT&T UNIX System V/386 R4, SCO OpenServer 5 / UnixWare 7, Solaris 2.5.1 to 10, OpenSolaris, OpenIndiana, MINIX 3, GNU Hurd |
| Classic open source | Linux (Slackware, Red Hat 5 to 9, Debian 2 to 4, SUSE 6 to 9), FreeBSD 2 to 6, NetBSD, OpenBSD |
| Others | BeOS R5, Haiku, Syllable / AtheOS, OPENSTEP 4.2, QNX 4 / 6, QNX 4 demo disk, ReactOS, KolibriOS, TempleOS, HelenOS, Visopsys |
| OpenVMS | VSI OpenVMS x86-64 V9.2-3 (UEFI, disk image). VAX and Alpha run in an emulator VM: see [docs/openvms.md](docs/openvms.md) |

## Requirements

- HPE Morpheus 9.1.2 (tested on 9.1.2.1; the plugin declares a minimum of 9.0.0) with an **HVM cluster**.
- HVM hosts with `python3` and `python3-libvirt` (tested on Ubuntu 26.04, QEMU 10.2.1, libvirt 12.0.0), running the Morpheus agent.
- A Morpheus user that can provision on the HVM cloud, stored as a **Trust credential** (API key, or username and password).
- A NAS share for your ISO and floppy images, added to the HVM cluster as a **datastore** (NFS, read-only is fine). Optional, but needed for floppies and NAS import.

## Quick start

1. Download `legacy-os-lab-<version>-all.jar` from Releases, or build it: `cd plugin && ./gradlew shadowJar` with JDK 17.
2. In Morpheus: **Administration > Integrations > Plugins > Add**, upload the jar.
3. Open the plugin's settings and fill in **API credential** and **Media datastore** (fill every field you use in one save: Morpheus replaces the whole plugin configuration on each save).
4. Open `https://<your-appliance>/plugin/legacyOsLab`, go to **Setup**, create the **Legacy OS Lab** service plan, then **Host Helper > Install / update on every HVM host**.
5. **Media**: import your install ISO or floppy images.
6. **Catalog**: pick a profile and press **Provision**. Open the instance's console in Morpheus and install the OS.

The full walk-through is in [docs/installation.md](docs/installation.md).

## Documentation

| Guide | What it covers |
|---|---|
| [Installation](docs/installation.md) | Build or download, upload, credential, datastore, service plan, helper, first VM |
| [Configuration](docs/configuration.md) | Every plugin setting and what it does |
| [How it works](docs/how-it-works.md) | Native layer vs overlay, the provisioning sequence, the helper, the agent, the plugin's API routes |
| [Using the plugin](docs/using-the-plugin.md) | Each tab: Catalog, Provision, Lab VMs, Media, Host Helper, Setup |
| [OS profiles](docs/profiles.md) | Every profile with its hardware and install recipe, as measured |
| [Media recipes](docs/media-recipes.md) | Non-bootable CDs, transfer disks, bin/cue track splits, floppy images, disk images |
| [Host helper](docs/host-helper.md) | `legacy-os-overlayd`, the overlay file format and every overlay key |
| [VirtIO](docs/virtio.md) | Which guests have working virtio drivers, which release, and how to switch |
| [OpenVMS](docs/openvms.md) | OpenVMS x86-64 on KVM, and VAX / Alpha under SIMH and AXPbox |
| [Troubleshooting](docs/troubleshooting.md) | Symptoms, causes and fixes found in the lab |
| [Building and contributing](docs/building.md) | Build, versioning, adding or changing a profile, regenerating the docs |
| [Changelog](CHANGELOG.md) | Release history |

## Licence

Legacy OS Lab is released under the [Apache License 2.0](LICENSE). See [NOTICE](NOTICE).

## Licensing and media

This project contains no operating system media, product keys, licence files or PAKs, and never downloads commercial software. For commercial systems you supply your own licensed media and enter your own keys at the installer's licence prompt. Profiles marked **free** link to the official download page of an open-source or freely distributed system.

Legacy OS Lab is a community plugin. It is not made, supported or endorsed by Hewlett Packard Enterprise, Microsoft, IBM, Novell, VSI or any other vendor named here. Product names are trademarks of their owners.
