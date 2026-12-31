# Host helper: legacy-os-overlayd

`legacy-os-overlayd` keeps each lab VM's legacy hardware in place on the HVM hosts. The plugin ships it inside the jar (`plugin/src/main/resources/legacy-os-lab/host/legacy-os-overlayd.py`) and deploys that copy through the Morpheus agent.

- [What it does](#what-it-does)
- [Install, update, status](#install-update-status)
- [Command line](#command-line)
- [Overlay file format](#overlay-file-format)
- [Overlay keys](#overlay-keys)
- [Changing a VM's overlay](#changing-a-vms-overlay)
- [Limits and caveats](#limits-and-caveats)

## What it does

Morpheus 9.1.2 regenerates a VM's whole libvirt domain on most Reconfigures and some power operations (an undefine plus define). Anything Morpheus has no field for is lost at that point. The helper:

1. connects to `qemu:///system` and registers for libvirt lifecycle events,
2. at start-up reconciles every domain that has an overlay file,
3. on every `DEFINED` event, reads the domain's **inactive** XML, applies the overlay and defines the result,
4. writes a status file with what it changed,
5. since 0.4.0, also watches the VM folders under `/var/morpheus/kvm/vms` and `/var/morpheus/kvm/local`. When Morpheus writes `<vm>.tmp.xml` for a rebuild, the helper adds the overlay to that file before Morpheus defines it. Step 3 stays as the fallback.

Safety rules built into it:

- Only domains with an overlay file are touched. Every other VM on the host is ignored.
- Only the elements an overlay key names are changed.
- An overlay that would change nothing causes no define, so the helper's own define does not trigger a loop.
- Any error leaves the domain exactly as Morpheus defined it, and is logged and written to the status file.
- `<vm>.tmp.xml` is edited only when libvirt has already accepted this exact overlay for this VM on this host, and accepts the edited XML too. Otherwise the file stays as Morpheus wrote it.

Measured re-apply time after a Morpheus rebuild: about 32 ms. Adding the overlay to `<vm>.tmp.xml` took 21 to 77 ms in seven rebuilds and 190 ms in one; Morpheus defined the file 30 to 450 ms after that.

To turn off only the `<vm>.tmp.xml` step, run `touch /etc/legacy-os-lab/no-inject` on the host. Delete the file to turn it on again. Neither needs a restart.

## Install, update, status

Use the **Host Helper** tab. Under the hood, the install script (run as root by the agent) does:

```bash
command -v python3                      # required
python3 -I -c 'import libvirt'          # required: apt-get install -y python3-libvirt
mkdir -p /etc/legacy-os-lab/overlays /usr/local/sbin
# write /usr/local/sbin/legacy-os-overlayd from the jar, py_compile it, chmod 755
# write /etc/systemd/system/legacy-os-overlayd.service
systemctl daemon-reload
systemctl enable legacy-os-overlayd
systemctl restart legacy-os-overlayd
```

The unit:

```ini
[Unit]
Description=Legacy OS Lab overlay re-apply helper (Morpheus plugin legacyOsLab)
After=libvirtd.service virtqemud.service

[Service]
ExecStart=/usr/bin/python3 -I /usr/local/sbin/legacy-os-overlayd
Restart=always
RestartSec=3

[Install]
WantedBy=multi-user.target
```

Status by hand on a host:

```bash
legacy-os-overlayd --version
systemctl status legacy-os-overlayd
journalctl -u legacy-os-overlayd -n 50 -o cat     # one line per apply, with the changes and define time
ls /etc/legacy-os-lab/overlays/                    # one JSON per VM (domain UUID)
cat /run/legacy-os-lab/<uuid>.json                 # last apply status for one VM
```

## Command line

| Command | Does |
|---|---|
| `legacy-os-overlayd` | Run as the daemon (what the service does) |
| `legacy-os-overlayd --version` | Print the version |
| `legacy-os-overlayd --apply <uuid>` | Apply the overlay to one domain now and print its status JSON. Used by the plugin. |
| `legacy-os-overlayd --once` | Apply to every domain with an overlay, then exit |

The status JSON looks like:

```json
{"uuid": "0f6c...", "name": "legacy-dos-01", "overlay": "/etc/legacy-os-lab/overlays/0f6c....json",
 "reason": "defined", "time": "2026-12-12T16:18:01Z",
 "changes": ["hyperv removed", "timer hpet off", "cpu model=pentium", "cdrom -> ide hdc", "nic model=ne2k_pci", "video=cirrus", "sound=sb16"],
 "daemon": "0.4.0-test1", "defineMs": 31, "restartNeeded": false}
```

`restartNeeded: true` means the VM was running when the definition changed: the new hardware takes effect at its next power off and on.

## Overlay file format

One JSON object per VM at `/etc/legacy-os-lab/overlays/<libvirt-domain-uuid>.json`. The domain UUID is the Morpheus server's `uuid`. The plugin writes the file on **every host of the VM's cluster**, so it is already there when the VM moves. Directories matching `/mnt/*/legacy-os-lab/overlays` are searched too (first hit wins), so an overlay folder on a shared datastore also works.

The plugin writes the profile's overlay (defaults merged) plus two bookkeeping keys:

```json
{
  "profile": "msdos-622",
  "instanceId": 412,
  "cdromBus": "ide",
  "hyperv": false,
  "hpet": false,
  "videoModel": "cirrus",
  "diskIo": "threads",
  "cpuModel": "pentium",
  "nicModel": "ne2k_pci",
  "soundModel": "sb16",
  "clockOffset": "localtime",
  "usbTablet": false,
  "floppy": {"file": "/mnt/<datastore>/<images folder>/417/disk1.img", "boot": true}
}
```

The overlay file holds no VM name; use the plugin's Lab VMs tab, or `virsh domname <uuid>`, to map it to a VM.

## Overlay keys

Profile defaults (applied to every profile unless it overrides them): `cdromBus: "ide"`, `hyperv: false`, `hpet: false`, `videoModel: "vga"`, `diskIo: "threads"`.

### Platform and CPU

| Key | Type | Effect | Why / who needs it |
|---|---|---|---|
| `cpuModel` | string, a QEMU CPU model (`486`, `pentium`, `pentium2`, `pentium3`, `qemu32`, ...) | Replaces the CPU with `mode='custom' match='exact' check='none'` and that model (fallback allowed), keeping the NUMA cell. Also removes `<maxMemory>` unless `memoryHotplug: true`. | NT 3.51 needs `486` (STOP 0x50 otherwise), NT 4 needs `pentium` (`pentium2` gives STOP 0x1E in hal.dll), OS/2, QNX, Solaris 10 1/06, Debian 2.x need `pentium3`. Old models have 32 physical address bits, so QEMU refuses to start with Morpheus's ~30 GB `maxMemory`. |
| `cpuFeaturesOff` | list of CPU flag names | Adds `<feature policy='disable'>` for each, when the CPU model is (re)written | Solaris 2.5.1/2.6: `["pse"]`. NetWare 6.5: `pcid, spec-ctrl, ssbd, ibpb, virt-ssbd, amd-ssbd, amd-no-ssb, aes, x2apic, tsc-deadline, hypervisor, arat`. |
| `vcpus` | integer | Sets `<vcpu>` to exactly N (drops `current`), the NUMA cell to CPUs `0` or `0-(N-1)`, and removes `<topology>` | Morpheus emits 32 vCPU slots. QNX 4, Solaris 2.x, BeOS, OPENSTEP, OS/2, eComStation and Windows ME hang or misbehave on the extra slots: use `1`. |
| `accel` | `"tcg"` | Domain type `qemu` (software emulation) instead of `kvm` | Windows 95 "Windows protection error" (IOS) on fast CPUs, together with `qemuArgs ["-icount","shift=4,sleep=on"]`. |
| `acpi` | `false` | Removes `<acpi/>` | Kernels that crash on ACPI tables (some Solaris 2.x, Visopsys tests). |
| `apic` | `false` | Removes `<apic/>` | Experiments with pre-APIC kernels. |
| `hyperv` | `false` | Removes `<hyperv>` and the `hypervclock` timer | Every legacy guest (default). |
| `hpet` | `false` | Turns the HPET timer off | Every legacy guest (default). |
| `kvmclock` | `false` | Turns the kvmclock timer off | Guests that misread paravirtual clocks. |
| `clockOffset` | `"localtime"` or `"utc"` | Sets `<clock offset>` | DOS and Windows 9x keep the RTC in local time. |
| `memoryHotplug` | `true` / `false` | `false` removes `<maxMemory>`; `true` keeps it even with a `cpuModel` | See `cpuModel`. |
| `qemuArgs` | list of strings | Appends `<qemu:arg>` entries to `<qemu:commandline>` | `-no-fd-bootchk` (UnixWare install floppy has no 55AA signature), `-icount shift=4,sleep=on` (Windows 95). |

### Disks and CD-ROM

| Key | Type | Effect | Why / who needs it |
|---|---|---|---|
| `diskIo` | `"threads"` (or another libvirt `io` value) | Sets `io` on every disk driver | With Morpheus's `io_uring` + `cache='none'` on NFS, SeaBIOS int13 reads of an IDE disk hang forever (BSY). `threads` fixes every BIOS-booted guest (default). |
| `cdromBus` | `"ide"` or `"sata"`/`"scsi"` | Moves every CD-ROM to that bus (`hdc`, `hdd`, ... for IDE). A CD-ROM that already has a usable name keeps it. | Morpheus always puts the CD on SATA; most old installers only see an ATAPI CD on IDE (default). OpenSolaris live CD fails to mount from SATA. |
| `cdromTarget` | `"hdd"` etc. | Puts the first CD-ROM on that target | OPENSTEP 4.2 needs the CD on the secondary slave (`hdd`). |
| `scsiModel` | `"am53c974"`, `"lsilogic"`, ... | Sets the model of every SCSI controller, adding one if a disk is on the SCSI bus | NeXTSTEP 3.3 (AMD PCscsi driver), Solaris 8 experiments. |
| `diskGeometry` | `{"cyls":1024,"heads":16,"secs":63,"trans":"none"}` | Fixed CHS geometry on the first disk | NetWare 3.12 `IDE.DSK` corrupts volumes on a BIOS-translated disk; 1024/16/63 with no translation fixes it (disk shows as 504 MB). |
| `floppy` | `{"file": "<path>", "boot": true/false, "readonly": true}` or `{"file": null}` | Adds or changes `fda` on the floppy controller, optionally first in boot order (other boot orders shift down); `file: null` removes the drive | Boot diskettes, driver disks, licence disks. Set from Lab VMs > Floppy A:. |

### Devices

| Key | Type | Effect | Why / who needs it |
|---|---|---|---|
| `nicModel` | `ne2k_pci`, `pcnet`, `tulip`, `rtl8139`, `e1000`, `e1000e`, `ne2k_isa`, `virtio` | Sets every interface's model, keeping Morpheus's network, VLAN and MAC | DOS/Windows 3.x NE2000 drivers (`ne2k_pci`), NT, OS/2, NetWare 4+, SCO and Windows 98/ME (`pcnet`), QNX 4 (`tulip` or `rtl8139` with Net.rtl), OpenVMS (`e1000e`). |
| `isaNic` | `{"iobase": 768, "irq": 10}` | With `nicModel: "ne2k_isa"`: a `qemu:override` that moves `net0` onto the ISA bus with that I/O base and IRQ | NetWare 3.12 has no PCI NIC driver. `NE2000.LAN PORT=300 INT=A`. |
| `videoModel` | `vga`, `cirrus`, ... | Sets the video model (16 MB VRAM for vga/cirrus, override with `videoVramKiB`) | NT 4 and Windows 9x need Cirrus for more than 640x480; eComStation's desktop hangs on standard VGA and works on Cirrus. |
| `videoVramKiB` | integer | VRAM for vga/cirrus | Rarely needed. |
| `soundModel` | `sb16`, `ac97`, `es1370`, `pcspk`, `null` | Replaces the sound card; `null` or empty removes it | DOS games and Windows 3.x/9x (`sb16`). |
| `usbTablet` | `false` | Removes the USB tablet | DOS mouse drivers and old OSes expect a PS/2 mouse only. |

## Changing a VM's overlay

1. Find the VM's domain UUID (Lab VMs shows it, or `virsh domuuid <name>` on its host).
2. Edit `/etc/legacy-os-lab/overlays/<uuid>.json` on the host the VM is on. Keep it valid JSON. `python3 -m json.tool <file>` checks it.
3. Press **Lab VMs > Re-apply**. The plugin reads the overlay from the owning host, writes it to every host of the cluster and applies it.
4. Power the VM off and on.

Edit the overlay, not the domain. A hand edit of the domain XML (`virsh edit`) for anything an overlay key covers is reverted by the helper at the next define.

## Limits and caveats

- **Removing a key does not undo it.** The helper only applies what an overlay says. If you remove `accel`, `qemuArgs`, `cpuModel`, `diskGeometry` or `isaNic` from an overlay, the domain keeps the old setting until Morpheus rebuilds it from scratch. Undo by hand (`virsh edit`: domain `type='kvm'`, remove the `qemu:commandline` / `qemu:override` block, the `<geometry>` element) after removing the key.
- **`cpuFeaturesOff` is written only when the CPU model is rewritten.** If the model is already right, a changed flag list is not applied. Force it by removing the `<model>` line from the CPU with `virsh edit`; the resulting define makes the helper rebuild the CPU with the new list.
- **Things there are no keys for yet** need a hand edit, and are lost when Morpheus regenerates the domain: a second CD-ROM, an extra disk (for example a transfer disk), boot order other than floppy-first.
- **A start right after a Reconfigure can use the old memory size.** Morpheus can send the start before it writes the new definition. The helper cannot change that order: wait until the Reconfigure has finished.
- **Overlays edited on one host only** do not follow the VM. Press **Re-apply** while the VM is on the host with the right file: it copies that host's file over the others.
- **Running VMs** keep their running hardware until a power off and on. Floppy media is the exception: it swaps live once the drive exists.
- **The helper does not manage VMs without an overlay.** Adopting a VM created outside the plugin means writing an overlay file for it by hand (copy a profile's overlay and add `"profile"`).
