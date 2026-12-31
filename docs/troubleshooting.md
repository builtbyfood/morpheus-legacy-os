# Troubleshooting

Everything here was hit in the lab on Morpheus 9.1.2.1 with QEMU 10.2.1 and libvirt 12.0.0. Start with the plugin's own signals: the Provision log, the Lab VMs overlay column, and `journalctl -u legacy-os-overlayd` on the host.

- [Plugin and setup](#plugin-and-setup)
- [Provisioning](#provisioning)
- [Overlay and host helper](#overlay-and-host-helper)
- [Media and floppies](#media-and-floppies)
- [Guest boot problems](#guest-boot-problems)
- [Per-OS gotchas](#per-os-gotchas)
- [Still failing](#still-failing)
- [Useful host commands](#useful-host-commands)

## Plugin and setup

### The page redirects to the sign-in page
Plugin routes need a signed-in **browser session** and the **admin-cm: Full** permission. API tokens are redirected to sign-in. Open the page from a browser where you are signed in to Morpheus.

### The header says "not connected"
- **"no credential set"**: fill in **API credential** (or the fallback API token) and save.
- **401 / unauthorized**: the API-key credential's token expired or was revoked. Replace the secret, or switch to a username-and-password credential, which the plugin refreshes itself.
- **credential not found**: use the numeric credential ID.
- **connection refused**: check **Appliance URL**. `https://127.0.0.1` works on the appliance itself.

### Settings disappeared after a save
Morpheus replaces the whole plugin configuration on every save. Re-enter every field in one save, then check the Setup tab.

### The page shows an older plugin version than the one installed
The header shows the version constant compiled into the plugin. If it lags the jar's version, the build forgot to bump it; behaviour follows the installed jar.

## Provisioning

### "Capacity or Availability Limit Reached for Cluster"
Morpheus checks the chosen host's free memory: maximum memory times the provisioning percentage, minus reserved memory, minus **current live use**, must exceed the plan's memory. A host running a few VMs can refuse a 4 GB VM while another host has room. Pick a host with free memory in the Provision tab, stop or delete finished lab VMs, or use a smaller size.

### "no resource pool for that cluster"
The plugin needs the cluster's resource pool (`/api/options/zonePools`). Check that the cluster is healthy and visible to the plugin's user.

### "no service plan fits"
Create the Legacy OS Lab plan from the Setup tab, or make a custom-size KVM plan available to the cloud.

### "<profile> boots from a disk image ... not an install CD"
Disk-boot profiles (OpenVMS x86) need a qcow2, vmdk or vhd virtual image as boot media. Import the system disk on the Media tab with **Boot disk needs UEFI** ticked.

### The job stops at "instance status provisioning" for 30 minutes
Guests without a Morpheus agent never report a network address. Profiles that expect this use `waitForMorpheus: false` and finish on the host. For another profile, the VM is usually running fine: open the console. To stop such an instance when Morpheus refuses, power it off on its host with `virsh destroy <uuid>`.

### "server has no domain uuid or host yet"
Morpheus had not placed the VM when the plugin asked. Press **Re-apply** in Lab VMs once the instance shows a host.

## Overlay and host helper

### Lab VMs shows "not applied yet" or an error
- `helper not installed on this host`: Host Helper > Install / update.
- `python3-libvirt missing`: install it on the host, then install the helper again.
- Any other error is the libvirt define error; the domain stays as Morpheus built it. Check `journalctl -u legacy-os-overlayd`.

### Hardware changes do not show in the guest
The helper changes the **persistent** definition. A running VM keeps its current hardware until it is powered **off and on** (a guest reboot is not enough). Lab VMs > Re-apply then power cycle.

### My `virsh edit` change was reverted
The helper rewrites every element its overlay names on each define. Change the overlay file instead and Re-apply. Video, CPU, NIC, CD bus and sound edits all revert this way.

### A snapshot fails with "no disk named 'hdc'"
Helper 0.3.5 and older could rename the CD-ROM from `hdc` to `hdd` after a rebuild. Update the helper to 0.4.0-test1 or newer, then Reconfigure the stopped VM once so that Morpheus writes its own CD name again.

### I removed a key from the overlay and nothing changed back
The helper applies what is in an overlay but does not undo a key that was removed. Undo `accel`, `qemuArgs`, `cpuModel`, `diskGeometry`, `isaNic` by hand with `virsh edit`. See [host-helper.md](host-helper.md#limits-and-caveats).

### A changed `cpuFeaturesOff` list has no effect
The flag list is written only when the CPU model is rewritten. Remove the `<model>` line from `<cpu>` with `virsh edit`; the helper then rebuilds the CPU with the new list.

### Lab VMs lists many "not defined" UUIDs
Those are overlays of deleted VMs. Press **Remove overlay** on each.

## Media and floppies

### "Media datastore ... is not on the cluster of host ..."
The datastore must belong to the HVM cluster (Infrastructure > Clusters > cluster > Storage > Data Stores) so Morpheus mounts it on every host. A datastore of another cluster or a storage provider of another kind is not enough.

### NAS import stays in "uploading" and fails
The appliance must reach the host's IP on the temporary port the import uses. Check firewalls between the appliance and the hosts. The import gives up after 30 minutes and removes the temporary server.

### "floppy: set Virtual images folder"
Fill in the [virtual images folder](configuration.md#virtual-images-folder): the folder inside the media datastore where Morpheus stores images as `<id>/<file>`. Floppy images must live on a storage provider that is inside that datastore.

### "image <id> not found under <folder>"
The image is stored on another storage provider, or the folder setting is wrong. Look on a host: `ls <datastore mount>/<folder>/<id>/`.

### The floppy changed but the guest still reads the old disk
Some drivers never notice a media change. OS/2 Warp 4's floppy driver issues no reads at all after a live swap. Others need the drive door "opened": eject (Floppy A: = empty, Set), then insert the new disk.

### The CD is not bootable / setup asks for the CD it booted from
See [media-recipes.md](media-recipes.md): boot floppy plus CD, transfer disk, per-track ISOs.

## Guest boot problems

| Symptom | Cause | Fix |
|---|---|---|
| BIOS hangs reading the hard disk (XP first boot, DOS, NT) | Morpheus's `io_uring` + `cache=none` on NFS hangs SeaBIOS int13 reads | `diskIo: "threads"` (profile default) |
| QEMU refuses to start: "phys-bits too low" | Old CPU model (32 address bits) with Morpheus memory hot-plug | The helper removes `<maxMemory>` whenever it sets `cpuModel` |
| Guest hangs or panics early, or loops at boot on an old kernel | It sees 32 vCPU slots | `vcpus: 1` |
| NT 4: STOP 0x1E in hal.dll on first boot | CPU model too new | `cpuModel: "pentium"` |
| NT 3.51: STOP 0x50 in setupdd after disk 2 | CPU model too new | `cpuModel: "486"` |
| Windows 95: "Windows protection error" | CPU too fast | `accel: "tcg"` + `qemuArgs ["-icount","shift=4,sleep=on"]` |
| Windows 98/ME setup crashes in hardware detection, or Explorer errors | Fast-CPU bugs, Hyper-V enlightenments | patcher9x before setup, `hyperv`/`hpet` false, `vcpus: 1`, `setup /is /p j` |
| Windows ME setup restarts to a black screen | Known ME setup hang on QEMU | Power off and on (destroy and start); setup continues |
| Solaris 10 1/06 reboot loop | 64-bit kernel on a new CPU model | `cpuModel: "pentium3"` |
| Solaris 2.5.1 crashes enabling 4 MB pages | PSE on modern Intel | `cpuFeaturesOff: ["pse"]`, `acpi: false`, `vcpus: 1` |
| NetWare 6.5 abends in EMSECURE.NLM | Modern CPU flags | `cpuModel: "pentium3"` with the `netware` profile's flag list masked |
| NetWare 3.12 "mirror copies of the FAT don't match" | IDE.DSK and BIOS-translated geometry | `diskGeometry` 1024/16/63, trans none (profile `netware3`) |
| eComStation / ArcaOS phase 2 or desktop hangs at PMSHELL.EXE | Standard VGA | `videoModel: "cirrus"`, `vcpus: 1` (profile `arcaos`) |
| NT 4 screen goes blank at 800x600 | Standard VGA does 640x480 only in NT 4 | Boot the "[VGA mode]" entry, install the inbox Cirrus driver (profile uses Cirrus) |
| OpenSolaris live CD drops to maintenance | CD on SATA | `cdromBus: "ide"` |
| Floppy refuses to boot ("not a bootable disk") with a good image | No 55AA signature | `qemuArgs: ["-no-fd-bootchk"]` |
| Old NIC driver finds no card | Wrong model for the driver | ne2k_pci for DOS/Win 3.x, pcnet for NT/OS/2/NetWare 4+/SCO/9x, tulip or rtl8139 for QNX 4, ne2k_isa for NetWare 3.12 |
| QNX 4.25 network sends but never receives | QEMU tulip drops received frames | `nicModel: "rtl8139"` with `Net.rtl` |
| Mouse pointer drifts from the browser cursor | Guest PS/2 acceleration | Use the keyboard; `usbTablet: false` keeps old drivers on PS/2 |

## Per-OS gotchas

- **MS-DOS 6.22**: keep the first partition under 2 GB (FAT16); DOS ignores partition type 0E and space past 504 MB on some setups. Keys can "stick" in DOS when sent from automation: press Shift once.
- **Windows 98 SE CD**: the El Torito prompt times out fast; press 2 (Boot from CD-ROM), then 1 (Start Windows 98 Setup).
- **Windows Server 2003 R2**: after first logon, setup asks for CD 2; swap the CD.
- **Syllable**: in GRUB choose the VirtualBox entry (no SMP/ACPI). Log in by clicking the Privileged icon. `shutdown` in a terminal powers off.
- **QNX 4.25**: boot the original 4.25 install CD, not the 2010 update CD. Photon from disk can hang; boot to text and start it later.
- **NetWare 3.12**: in `AUTOEXEC.NCF` mount volumes first and then load `NE2000 PORT=300 INT=A` (a load right after boot fails its RAM test). TCP/IP needs a classful mask (255.255.255.0); /25 is rejected. Shut down with `down` then `exit`.
- **OPENSTEP 4.2**: needs a patched boot CD (community `OPENSTEP-BOOTCD-INTEL`, English base), CD on the secondary slave (`cdromTarget: "hdd"`), 1 vCPU. Phase 2 takes about 25 minutes.
- **eComStation 2.1**: dialogs answer to Enter more reliably than mouse clicks; a CMD window blocks shutdown (type `exit`).

## Still failing

Tried hard, not solved yet. Ideas welcome.

| OS | Where it stops | Next idea |
|---|---|---|
| Solaris 2.5.1 | Installs; disk boot hangs in the driver probe after the kernel banner | `b -a` and skip ISA probes; fewer devices |
| Solaris 2.6 | DCA hangs at "Enumerating buses" | An older SeaBIOS; libvirt has no PCI-less machine with IDE |
| Solaris 7 | Assertion in pci1275.c | As 2.6 |
| Solaris 8 | "Mount Failed" on the IDE CD (known QEMU issue); SCSI CD not offered as boot device | 2/02 or later media; a disk image of the CD |
| OS/2 Warp 4 | "Insert Diskette 2" repeats | One 2.88 MB boot image holding diskettes 0 to 2 |
| NetWare 6.5 | Stops at JNET.NLM | 6.5 SP8 overlay CD; skip the Java GUI |
| NeXTSTEP 3.3 | Driver floppy prompts reject every disk | Different driver disk set |
| QNX 6.3 Runtime Kit | Loader stalls at the ".altboot" dots | It is a runtime kit, not an installer: use a QNX 6 installer CD |
| Visopsys 0.74 | "No disks" after the kernel starts | A newer release |

## Useful host commands

Run from a Morpheus task or the host console, as root.

```bash
virsh list --all                                        # domains on this host
virsh domname <uuid>; virsh domuuid <name>              # map names and UUIDs
virsh dumpxml --inactive <uuid> | less                  # what the helper produced
virsh domblklist <uuid>                                 # disks and CD targets
virsh change-media <uuid> hdc /path/to.iso --update --live   # swap a CD
virsh change-media <uuid> fda --eject --live            # eject the floppy
virsh send-key <uuid> KEY_LEFTCTRL KEY_LEFTALT KEY_DELETE
virsh screenshot <uuid> /tmp/screen.png                 # what the console shows
virsh qemu-monitor-command <uuid> --hmp "xp /2000bx 0xb8000"   # read a VGA text screen headless
legacy-os-overlayd --apply <uuid>                       # apply an overlay now
journalctl -u legacy-os-overlayd -f                     # watch applies live
```
