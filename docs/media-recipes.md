# Media recipes

Old media often does not boot as it is. These are the conversions that were needed in the lab, in the order you are likely to meet them. Do them on any Linux machine (an HVM host is fine), then put the result on your media share and import it from the **Media** tab.

Never use product keys, serial numbers or licence files that come with downloaded media (readme files, archive metadata, `serial.txt`, `.key` files). Enter your own licence at the installer prompt.

- [Images Morpheus accepts](#images-morpheus-accepts)
- [Floppy images](#floppy-images)
- [CDs that are not bootable: boot floppy + CD](#cds-that-are-not-bootable-boot-floppy--cd)
- [CDs that are not bootable: transfer disk](#cds-that-are-not-bootable-transfer-disk)
- [bin/cue and multi-track CDs](#bincue-and-multi-track-cds)
- [Compressed archives](#compressed-archives)
- [Pre-installed disk images (vmdk, qcow2)](#pre-installed-disk-images-vmdk-qcow2)
- [Preparing a disk offline](#preparing-a-disk-offline)
- [Windows 9x on fast CPUs](#windows-9x-on-fast-cpus)
- [Getting files into a running guest](#getting-files-into-a-running-guest)

## Images Morpheus accepts

| You have | Import as | Notes |
|---|---|---|
| `.iso` | iso | Attached as the CD-ROM. The overlay moves it to IDE. |
| `.img`, `.ima`, `.vfd`, `.flp` (1.44 MB, 2.88 MB, 360 KB...) | raw | Usable as **Floppy A:** from Lab VMs. Needs the [virtual images folder](configuration.md#virtual-images-folder) setting. |
| `.qcow2`, `.vmdk`, `.vhd` | disk image | Becomes the VM's root volume (no install CD). |
| `.bin/.cue`, `.nrg`, `.mdf`, `.7z`, `.zip` | convert first | See below. |

## Floppy images

Raw images of 1.44 MB or 2.88 MB diskettes work as they are. Some archives ship them under other names: the QNX 4 demo disk's `qnxdemo.dat` is a raw 1.44 MB image, NeXTSTEP floppies come as `.floppyimage`. Rename to `.img` before import.

A floppy without a boot signature (`55 AA` at offset 510), such as the UnixWare 7.1 install disk 1, is refused by SeaBIOS. The `sco` profile adds `qemuArgs: ["-no-fd-bootchk"]` for that. Check a disk with:

```bash
xxd -s 510 -l 2 disk1.img     # bootable shows: 55aa
```

To make an image from a real diskette on Linux: `dd if=/dev/fd0 of=disk1.img bs=512`.

## CDs that are not bootable: boot floppy + CD

Many 1990s CDs expect you to boot a floppy first (Windows 95 retail CD with a boot disk, NetWare 3.12/4.x, Slackware 3.x, Solaris 2.5.1 to 8 with the Device Configuration Assistant, NT 3.51, OS/2 Warp 4).

1. Import the CD as iso and the boot floppy as raw.
2. Provision with the CD as boot media.
3. Lab VMs > Floppy A: = boot floppy, tick **boot from it**, **Set**, then power the VM off and on (the floppy drive is added at power-on).
4. Swap further diskettes from Lab VMs when the installer asks.

For DOS, the MS-DOS 6.22 boot CD or disk 1 has an ATAPI CD driver (OAK) that finds the IDE CD.

## CDs that are not bootable: transfer disk

Some CDs hold only files and the files must be on a hard disk for setup (Windows NT 4 from BackOffice, Windows for Workgroups from an OEM CD, PC DOS 7). Build a small FAT16 "transfer disk" with the files and attach it as a second IDE disk:

```bash
# 400 MB disk, one primary FAT16 partition, type 06 (DOS 6.22 ignores type 0E and partitions past 504 MB)
qemu-img create -f raw xfer.img 400M
echo ',,6,*' | sfdisk xfer.img
# format the partition and copy files with mtools (offset = 2048 sectors * 512)
echo 'drive x: file="xfer.img" offset=1048576' > mtoolsrc
MTOOLSRC=mtoolsrc mformat -v XFER x:        # FAT16 at this size (do not add -F, that makes FAT32)
MTOOLSRC=mtoolsrc mcopy -s /path/to/cd/I386 x:/
qemu-img convert -f raw -O qcow2 xfer.img xfer.qcow2
```

Attach `xfer.qcow2` as `hdb` (a hand edit or a Morpheus data volume on IDE), boot DOS, then:

- **NT 4**: `D:\I386\WINNT /B`.
- **PC DOS 7**: boot MS-DOS 6.22 disk 1, F3 out of Setup, FDISK, reboot, `FORMAT C:`, then `D:\PCDOS70\SETUP` and change "Install to Path" to `C:\DOS`.
- **WfW 3.11**: `D:\WFW311\SETUP`.

Detach the transfer disk afterwards. A second disk added by hand is lost when Morpheus regenerates the domain.

## bin/cue and multi-track CDs

QEMU presents one data track per CD. Convert raw 2352-byte sectors to 2048-byte ISO sectors, one ISO per track:

```bash
# with bchunk
bchunk image.bin image.cue track     # -> track01.iso, track02.iso, ...
```

Or with a few lines of Python when bchunk is not available (MODE1/2352: user data is bytes 16 to 2064 of each sector):

```python
import sys
src, dst, start, count = sys.argv[1], sys.argv[2], int(sys.argv[3]), int(sys.argv[4])  # start/count in sectors, from the .cue INDEX lines
with open(src, 'rb') as f, open(dst, 'wb') as o:
    f.seek(start * 2352)
    for _ in range(count):
        o.write(f.read(2352)[16:16 + 2048])
```

**BeOS 5 Pro**: track 1 is the bootable "BeOS_Tools" track, track 2 is the x86 BFS install volume. Attach track 1 as the first CD (`hdc`) and track 2 as a second CD (`hdd`, secondary slave), 1 vCPU, then hold Space at boot and choose **Safe mode options > Don't call the BIOS**. Partition with Drive Setup > Setup > Partition > intel (one bootable 0xEB partition), initialize it as BFS in the installer and install the Be boot manager. "Don't call the BIOS" is needed on every boot, from the disk too. The second CD is a hand edit until the plugin can attach two CDs.

**AT&T UNIX System V/386 R4 (floppy sets)**: images in CCOPY `.DCF` format carry a 162-byte header; strip it to get a raw 1.44 MB image (`tail -c +163 disk.dcf > disk.img`). Swap floppies in place (change the media without ejecting first): an eject followed by an insert makes the SVR4 floppy driver fail.

## Compressed archives

`.7z`, `.zip` and `.rar` archives must be extracted before import. Hosts usually lack `7z`; extract on a workstation and copy the ISO to the share. Archives sometimes contain an ISO inside a folder named like an ISO (Syllable's `SyllableDesktop-0.6.7-1.i586.iso/SyllableDesktop/SyllableDesktop-0.6.7.i586.iso`): import the inner file.

## Pre-installed disk images (vmdk, qcow2)

Some systems ship as a ready system disk rather than an installer, notably the **VSI OpenVMS x86 Community** kit (`.vmdk` descriptor plus `-flat.vmdk`):

```bash
qemu-img convert -f vmdk -O qcow2 X86_V923-comm-2026.vmdk openvms-x86-community.qcow2
# if the descriptor can't find its flat file, rename the flat file to the name the descriptor lists
```

Import the qcow2 on the Media tab with **Boot disk needs UEFI** ticked, then provision with the `openvms-x86` profile and that image as boot media. See [openvms.md](openvms.md).

## Preparing a disk offline

When an installer's own partitioning tool fails (mouse clicks miss in Syllable's Disk Manager, a zeroed MBR hangs the boot), prepare the disk on the host while the VM is off:

```bash
modprobe nbd max_part=8
qemu-nbd --connect=/dev/nbd0 /path/to/vm-root.qcow2
echo ',,2a,*' | sfdisk /dev/nbd0        # one bootable partition, type 2a (AtheOS/Syllable AFS)
qemu-nbd --disconnect /dev/nbd0
```

Use type `0c` (FAT32 LBA) for Windows 9x/ME and `06` for DOS FAT16. Find the qcow2 path with `virsh domblklist <vm>`.

## Windows 9x on fast CPUs

Windows 95, 98 and ME were written for CPUs below about 2 GHz. On modern hosts:

- **Windows 95**: "Windows protection error" during boot. The `win95` profile runs it under TCG with a fixed instruction rate (`accel: "tcg"`, `qemuArgs: ["-icount", "shift=4,sleep=on"]`). It is slower but boots.
- **Windows 98 SE and ME**: patch the setup files with [patcher9x](https://github.com/JHRobotics/patcher9x) before installing (copy the CD's `WIN98` or `WIN9X` folder to `C:\`, run `patcher9x -auto C:\WIN9X`, then `C:\WIN9X\SETUP /is /p j`). `/p j` forces the ACPI HAL, which gives the PCnet NIC and a clean shutdown.
- The Windows ME retail ISO in some archives has no boot record: boot a Windows 98 SE CD's "Start from CD-ROM" for DOS, or prepare the disk offline, then run ME setup from the hard disk.

## Getting files into a running guest

- A small FAT disk image (see transfer disk above) attached as a second disk works for DOS, Windows, OS/2.
- An ISO built with `genisoimage -J -R -o files.iso <dir>` attached as the CD works for nearly everything.
- Networked guests can fetch over HTTP or FTP from a host running `python3 -m http.server`.
