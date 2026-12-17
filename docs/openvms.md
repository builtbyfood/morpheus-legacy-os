# OpenVMS

OpenVMS systems still running on ageing VAX, Alpha or x86 hardware can move onto Morpheus HVM in two ways:

1. **OpenVMS x86-64 (VSI V9.2-x)** runs on KVM directly. The `openvms-x86` profile provisions it.
2. **VAX and Alpha** cannot run on KVM (x86 only), but run inside a CPU emulator (open-simh, AXPbox, or the commercial Stromasys Charon) in an ordinary Linux VM on HVM.

## OpenVMS x86-64 on KVM

### Media and licence

- VSI's Community Program covers **x86-64 only**. It ships a **pre-installed system disk** (`X86_V923-comm-<year>.vmdk` plus its `-flat.vmdk`, about 8 GB) with a licence that lasts one year. There is no installer ISO in the community kit. Register at <https://vmssoftware.com/community/>.
- Licensed customers can boot the V9.2-x installation ISO instead (on the SATA CD).
- Never use PAKs found online. Community PAKs expire each year (the 2026 kit expires 31-JAN-2027); the next year's kit is a whole new system disk, so keep your data on a second disk.

### What KVM must provide (VSI V9.2-3 Installation Guide)

| Requirement | `openvms-x86` profile |
|---|---|
| q35 machine type | `native.machineType: "q35"` |
| UEFI (OVMF) with Secure Boot off | `native.uefi: true` (Morpheus uses its OVMF build with `secure='no'`) |
| at least 2 vCPUs, 8 GB RAM recommended | 2 cores, 4 GB (raise it if your host has room) |
| disk on SATA, virtio-scsi or virtio | `native.rootBus: "sata"` |
| e1000e or virtio NIC (e1000 also works) | Morpheus e1000, overlay `nicModel: "e1000e"` |
| serial console on COM1 | Morpheus provides a serial pty |
| no Hyper-V enlightenments or HPET | overlay `hyperv: false`, `hpet: false` |

The profile also sets `native.bootFrom: "disk"` (the system disk is the root volume, no CD) and `native.waitForMorpheus: false` (the guest has no Morpheus agent, so the plugin finishes provisioning on the host).

### Steps

1. Convert the community disk to qcow2:

   ```bash
   qemu-img convert -f vmdk -O qcow2 X86_V923-comm-2026.vmdk openvms-x86-community.qcow2
   ```

   If `qemu-img` can't find the flat file, rename it to the file name listed inside the `.vmdk` descriptor.
2. Put the qcow2 on your media share. In **Media**, tick **Boot disk needs UEFI**, then import it (OS type `other.64`).
3. **Provision** with the `openvms-x86` profile and that image as boot media, on a host with at least 4 GB free.
4. Connect to the serial console from the host: `virsh console <uuid>`. At `BOOTMGR>` type `BOOT DKA0` (the SATA disk). V9.2-3 can also use the graphics console: `BOOTMGR> OPA0`.

### Measured

Community 2026 disk, Morpheus 9.1.2.1, QEMU 10.2.1: q35 + OVMF (Secure Boot off), SATA root, 2 vCPU, 4 GB, overlay e1000e / HPET off / Hyper-V off / disk I/O threads.

- `BOOTMGR>` appears on serial COM1, `DEVICES` lists DKA0 as the SATA disk.
- `BOOT DKA0` reaches the login prompt in about 30 seconds.
- IE0 gets a DHCP address and reaches the internet. SSH, Apache and Samba start at boot.
- Morpheus keeps the instance in "provisioning / waiting for network" because there is no agent. Shut down from OpenVMS (`@SYS$SYSTEM:SHUTDOWN`), then power off on the host with `virsh destroy` if Morpheus still shows it running.
- The SYSTEM password comes with your VSI community registration.

## VAX and Alpha in an emulator VM

Measured setup: a Debian 13 HVM instance (2 vCPU, 4 GB) running the Morpheus agent, with the emulators built from source under `/opt/emu` (Debian 13 no longer packages simh). Each console runs in its own `screen` session.

| Guest | Emulated hardware | Result |
|---|---|---|
| NetBSD 11.1/vax | open-simh `vax` (MicroVAX 3900, KA655 ROM built in), 64 MB, RA92 disk, RRD40 CD, DELQA NIC on SIMH NAT | Installed from CD, autoboots from disk, DHCP and HTTP to the internet work |
| NetBSD 11.1/alpha | AXPbox (AlphaServer ES40, EV68CB 800 MHz), 1 GB, SRM V7.3-1, Symbios 53c810 SCSI (DKA0 disk, DKA100 CD) | Installed from CD, autoboots multi-user from DKA0. No NIC configured yet |

Gotchas:

- **SIMH**: `set cpu conhalt` plus `expect ">>>" send "boot dua0\r"` in the startup script gives an unattended boot. NetBSD 10 and later wait forever for entropy on an emulated VAX: set `entropy=` (empty) in `/etc/rc.conf`.
- **AXPbox**: the `ali_usb` (OHCI) device makes NetBSD panic after a warm SRM reset (`alpha_shared_intr_set_dfltsharetype on active intr`); remove it from `es40.cfg`. SRM settings that stick: `bootdef_dev dka0`, `auto_action boot`, `boot_osflags a` (without `a`, NetBSD/alpha boots single-user).
- **SRM firmware**: AXPbox needs HP's freely published ES40 SRM ROM image (`cl67srmrom.exe`). Get it from a source you trust and check its hash.

### Real OpenVMS on VAX or Alpha

- There are no hobbyist licences any more: HPE's programme ended in 2020 and VSI ended Alpha and Itanium community licences in 2025. Use the media and PAKs that came with the production system you are migrating.
- **VAX** (SIMH): `set cpu 512m`, `set cpu idle=VMS`, then `boot dua1` from the OpenVMS VAX CD.
- **Alpha** (AXPbox): boot DKA100 from the OpenVMS Alpha CD. AXPbox runs OpenVMS 8.4 and provides DE500 (`dec21143`) networking.
- For production, Stromasys **Charon-VAX** and **Charon-AXP** are the supported commercial equivalents and run on the same kind of Linux VM.
