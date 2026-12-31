# Changelog

Plugin versions are in `plugin/build.gradle`; helper versions are `VERSION` in `legacy-os-overlayd.py`. All measurements were on HPE Morpheus 9.1.2.1 with QEMU 10.2.1 and libvirt 12.0.0.

## 0.2.23 (helper 0.4.0-test1)
- Helper: adds the overlay to Morpheus's own `<vm>.tmp.xml` before Morpheus defines it, so the first definition after a rebuild already has the legacy hardware. The re-apply after a define stays as the fallback.
- Helper: a CD-ROM that already has a usable target name keeps it. Before, `hdc` could become `hdd` after a rebuild, and a Morpheus snapshot failed with "no disk named 'hdc'".
- Helper: keeps the `morpheus:` prefix in Morpheus's metadata block (it became `ns0:`).
- `touch /etc/legacy-os-lab/no-inject` on a host turns the new step off without a restart.
- Measured on one VM (Syllable/AtheOS profile family): six memory Reconfigures, a snapshot, and a start right after a Reconfigure.

## 0.2.22 (helper 0.3.5)
- New `att-svr4` profile (AT&T UNIX System V/386 Release 4.0 Version 2.1), measured: installs from floppies and boots to a console login; needs a fixed 1024/16/63 disk geometry.
- BeOS R5 profile measured: BeOS 5.0.3 Pro installs and boots from disk to the desktop (Don't call the BIOS on every boot).
- The page header now shows the correct plugin version.

## 0.2.21 (helper 0.3.5)
- ArcaOS 5 / eComStation 2 profile measured: eComStation 2.1 installs and reaches the desktop with Cirrus video and 1 vCPU (standard VGA hangs PMSHELL in phase 2).

## 0.2.20
- Windows ME profile measured (patcher9x, `setup /is /p j`, PCnet, 1 vCPU, Hyper-V and HPET off).

## 0.2.19
- Lab VMs: **Type into VM** sends text as key presses (US layout, Shift chords, optional Enter) to a running VM, for product keys and long commands.

## 0.2.18
- New `openvms-x86` profile (VSI OpenVMS x86-64 V9.2-3), measured.
- `native.uefi` is honoured at provision (OVMF, Secure Boot off).
- Media tab: **Boot disk needs UEFI** creates UEFI virtual images.
- `native.bootFrom: "disk"`: qcow2, vmdk and vhd images become the root volume; the wizard checks the chosen image.
- `native.waitForMorpheus: false`: agentless guests finish provisioning on the host (destroy, apply overlay, start).

## 0.2.17
- Every profile carries VirtIO results (`virtio.state`, `version`, `detail`). Catalog gains a **VirtIO drivers** column and filter.
- Windows Server 2003 / R2 and Syllable profiles measured.

## 0.2.16 (helper 0.3.5)
- Windows 98 SE measured (patcher9x, ACPI HAL, PCnet).
- New `netware3` profile (NetWare 3.12): ISA NE2000 and fixed disk geometry.
- Helper: `diskGeometry` and `nicModel: "ne2k_isa"` with `isaNic` (qemu:override onto the ISA bus, keeping Morpheus's network and MAC).

## 0.2.15 (helper 0.3.4)
- Helper: `scsiModel` (for example `am53c974` for NeXTSTEP, `lsilogic`).

## 0.2.14 (helper 0.3.3)
- Helper: `accel: "tcg"` with `qemuArgs` (Windows 95 with `-icount`), `vcpus` (cuts Morpheus's 32 vCPU slots), `cdromTarget` (OPENSTEP on the secondary slave).
- Windows 95, QNX 4.25 (rtl8139 networking), OPENSTEP 4.2 and KolibriOS measured.

## 0.2.5 to 0.2.13 (helper 0.3.1)
- Catalog grows to 34 profiles; round-by-round measurements of DOS, Windows 3.x to 7, NT, OS/2, NetWare, SCO, Solaris, BeOS, QNX, classic Linux and BSD, and the free hobby systems.
- Helper: `diskIo: "threads"` (fixes BIOS disk hangs with io_uring on NFS) becomes a default; `cpuFeaturesOff`; `qemuArgs`; floppy with boot order; memory hot-plug removal for old CPU models.
- Media from a Morpheus datastore, Setup checklist and the Legacy OS Lab service plan.

## 0.1.0 to 0.2.2
- First releases: catalog, provision wizard, host helper installed through the Morpheus agent, Lab VMs with re-apply and floppy swap, media import from a URL or a host path.
