# Using the plugin

Open `https://<your-appliance>/plugin/legacyOsLab` while signed in to Morpheus. The header shows the plugin version, the helper version bundled in the jar, and which Morpheus user the plugin is acting as.

The page has six tabs. A typical session uses them left to right: pick a profile in **Catalog**, register media in **Media**, build the VM in **Provision**, then drive the install with **Lab VMs** and the Morpheus console. **Host Helper** and **Setup** are for one-time setup and upgrades.

- [Catalog](#catalog)
- [Provision](#provision)
- [Lab VMs](#lab-vms)
- [Media](#media)
- [Host Helper](#host-helper)
- [Setup](#setup)
- [Driving an install](#driving-an-install)
- [Day-two operations](#day-two-operations)

> The screenshots are rendered from the plugin's own page code (0.2.21) with the Morpheus HPE theme and sample data: host, network and VM names are examples.

## Catalog

![Catalog tab](images/tab-catalog.png)

The catalog lists every profile from `profiles.json`.

| Column | Shows |
|---|---|
| OS | Profile name, family, the short install recipe, and the profile it needs first (for example Windows 3.x needs MS-DOS) |
| Media | **free** with a link to the official download, or **bring your own** for licensed systems |
| Hardware | RAM, disk, CPU model, NIC, video and sound the profile sets |
| Status | **measured** (booted and installed in the lab, with the date and what was seen), **partial**, **broken** or **untested** |
| VirtIO drivers | Whether virtio disk and network drivers work in that guest, which driver release, and how it was measured |
| Provision | Opens the Provision tab with this profile selected |

Two filters sit above the table:

- **Family**: DOS, Windows 3.x, Windows 9x, Windows NT, OS/2, NetWare, Unix, BSD, Linux, BeOS, NeXT, QNX, OpenVMS, Other free.
- **VirtIO**: any, works, partial, none, untested. Use "VirtIO works" to find guests that can move to virtio disks and NICs after install.

![Catalog with the VirtIO filter](images/catalog-virtio-filter.png)

Below the table, **Not possible on HVM/KVM** lists platforms KVM can't run (PowerPC and 68k Mac, Amiga, SPARC, POWER, PA-RISC, Itanium, MIPS/IRIX, and VAX/Alpha directly). The full per-profile reference is [profiles.md](profiles.md).

## Provision

![Provision tab](images/tab-provision.png)

| Field | Notes |
|---|---|
| Profile | Fills memory, disk and NIC type from the profile. The overlay, install recipe, media notes and console hint appear under the form. |
| Name | Letters, digits and dashes, up to 63 characters. Becomes the Morpheus instance name. |
| HVM cluster | Every HVM cluster Morpheus knows. |
| Host | The host to place the VM on. Pick one with enough free memory (see [troubleshooting](troubleshooting.md#capacity-or-availability-limit-reached-for-cluster)). |
| Network | Networks of the cluster's cloud. |
| Boot media | Active user virtual images. An **ISO** attaches as the CD-ROM. A **qcow2, vmdk or vhd** image becomes the root disk (required for disk-boot profiles such as OpenVMS x86). Choose "(none, attach later)" for floppy-only installs. |
| Memory (MB) | As small as 4 MB is accepted by the form; the Legacy OS Lab plan allows 16 MB to 4 GB. |
| Disk (GB) | Root disk size. Keep DOS-era disks small: see the profile's notes (for example FAT16 partitions under 2 GB, NetWare 3.12 under 504 MB). |
| Morpheus NIC type | rtl8139 or e1000, the card Morpheus creates. The overlay's NIC model replaces it on the host when the profile needs a different card. |

Press **Provision**. The log under the button follows the job: instance created (and on which plan), root volume or UEFI notes, instance status, stopping to apply the overlay, the list of overlay changes, starting, and finally "running. Open the console to install." The whole sequence is explained in [how-it-works.md](how-it-works.md#what-happens-when-you-press-provision).

## Lab VMs

![Lab VMs tab](images/tab-lab-vms.png)

Lists every VM that has an overlay, read from every HVM host through the agent. Press **Reload** to refresh.

| Column | Shows |
|---|---|
| VM | Instance name (or the domain UUID when the instance no longer exists) |
| Profile | The profile the overlay came from |
| Instance | Morpheus instance id |
| Host | Where the domain is defined now; "not defined" means no host has that domain (usually a deleted VM whose overlay was left behind) |
| Overlay | **applied** with the time of the last apply, or **not applied yet**, or the last error |

Actions per VM:

| Action | What it does |
|---|---|
| **Re-apply** | Writes the VM's current overlay to every host of its cluster again and applies it. Use it after editing an overlay file by hand or after moving a VM. A running VM picks up the hardware change at its next power off and on. |
| **Remove overlay** | Deletes the overlay and status files from every host. The VM keeps its current definition until Morpheus next rebuilds it, then has plain Morpheus hardware. Use it to clean up overlays of deleted VMs too. |
| **Floppy A:** + **boot from it** + **Set** | Picks a raw floppy image (an Active virtual image of type raw), optionally makes the floppy the first boot device, and applies it. If the VM is running and already has a floppy drive, the disk is swapped live (`virsh change-media`). Adding the drive itself needs a power off and on. Choose **(empty)** to eject; the drive disappears at the next power cycle. |
| **Type into VM** + **then Enter** + **Type** | Sends up to 1000 characters as key presses to the running VM (US layout, about 7 keys a second; capitals and shifted symbols are chorded with Shift; Tab and newline become Tab and Enter). Click the field inside the VM console first. Handy for product keys, long commands and installers that ignore the console's paste. The text is not stored or logged by the plugin. Characters that can't be typed are reported back. |

Multi-floppy installs (MS-DOS 6.22, Windows 3.x, NT 3.51, UnixWare) work by setting Floppy A: to disk 1 with **boot from it**, power cycling once so the drive exists, then setting disks 2, 3 and so on when the installer asks. Each swap is live.

## Media

![Media tab](images/tab-media.png)

Registers media you own as Morpheus virtual images. Nothing is downloaded on your behalf.

**Boot disk needs UEFI.** Tick this before importing a disk image that boots with UEFI (for example the OpenVMS x86 Community system disk). The image is then created with `uefi: true`. Disk images (qcow2, vmdk, vhd) become a VM's root volume; ISOs attach as a CD.

**From your NAS (through a host).** Pick a host that mounts the media datastore and press **List files**. The plugin lists `.iso .img .ima .vfd .flp .qcow2 .vmdk .vhd .vhdx .ova .raw` files up to four folders deep with their size. For each file you can set the image name (prefilled `legacy-<file>`) and the Morpheus OS type, then press **Import**. The host serves just that one file over HTTP for at most 30 minutes while Morpheus copies it into Virtual Images.

**From a URL.** Any http(s) URL the appliance can reach: your own web server, or an official free download from the catalog. Give an image name (letters, digits, dot, dash, underscore) and OS type.

**Image type** comes from the extension: `.iso` = iso; `.img .ima .vfd .flp .raw` = raw (floppy or raw disk); `.qcow2`, `.vmdk`, `.vhd/.vhdx`, `.ova` as named.

**Imports in progress** shows each import job until the image is Active or failed.

Media that won't boot as-is (bin/cue, multi-track CDs, non-bootable CDs, 7z archives, vmdk descriptors) needs preparing first: see [media-recipes.md](media-recipes.md).

## Host Helper

![Host Helper tab](images/tab-host-helper.png)

**Check hosts** asks every HVM host, through the agent, for the installed helper version, whether `legacy-os-overlayd` is active, and how many overlay files it has. **Install / update** on a row, or **Install / update on every HVM host**, deploys the helper bundled in the jar (shown in the page header). A host whose helper is older than the bundled one shows its version in amber with "bundled x.y.z" beside it, as hvm-host-4 does in the screenshot. The output of each install is shown below. The helper needs `python3-libvirt` on the host; the install reports clearly if it is missing. More in [host-helper.md](host-helper.md).

## Setup

![Setup tab](images/tab-setup.png)

A one-time checklist. **Check** refreshes it.

| Item | Ok when |
|---|---|
| Media datastore | The Media datastore setting is filled in |
| Host helper on every HVM host | Links to the Host Helper tab |
| "Legacy OS Lab" service plan | The plan exists; shows its id and clouds. Otherwise offers **Create Legacy OS Lab plan**. |

## Driving an install

Installs happen in the Morpheus **instance console** (the HTML5 console on the instance page). Some practical points from the lab:

- **Boot menus with short timeouts** (Windows 9x CD "Boot from CD-ROM", BeOS "hold Space", Solaris DCA): open the console before you press Start, or power on and immediately send the key.
- **Keys the console makes awkward** (Ctrl+Alt+Del, F-keys in some browsers, Alt combinations): use the console's own key menu, or Lab VMs > Type into VM for text.
- **Mouse drift** in old GUIs: most legacy guests use a PS/2 mouse with their own acceleration, so the pointer does not track the browser cursor exactly. Keyboard navigation (Tab, Enter, arrow keys, Alt+letter) is more reliable in installers.
- **Licence prompts**: enter your own key. The lab never uses keys from media metadata, readme files or public lists.
- **Power off cleanly** from the guest when it can, or with Morpheus Stop. NetWare: `down` then `exit` before stopping.
- **CD swaps** (multi-CD installs such as Server 2003 R2 CD 2, eComStation CD 2): until there is a CD picker in the plugin, swap with Morpheus (Reconfigure the instance's CD image) or on the host with `virsh change-media <vm> <target> <iso> --update --live`.

## Day-two operations

Lab VMs are ordinary Morpheus instances. Start, stop, snapshot, clone and delete them the normal way. The overlay follows the VM: it is written on every host of the cluster, and the helper re-applies it after any Morpheus redefine.

- **Delete** a VM in Morpheus, then **Remove overlay** in Lab VMs to tidy the hosts (the row shows "not defined").
- **Reconfigure** (memory, disk, network) keeps the overlay: Morpheus redefines the domain, and the helper adds the legacy hardware to the new definition or puts it back right after. Wait until the Reconfigure has finished before you start the VM. A running VM needs a power cycle for the hardware part to take effect.
- **Change hardware** that the profile set (CPU model, NIC model, vCPU slots and so on): edit `/etc/legacy-os-lab/overlays/<uuid>.json` on the hosts and press **Re-apply**, as described in [host-helper.md](host-helper.md#changing-a-vms-overlay).
- **Switch to virtio** after installing drivers in the guest: see [virtio.md](virtio.md).
