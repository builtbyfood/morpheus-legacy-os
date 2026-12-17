# VirtIO drivers

Every profile installs on emulated legacy hardware (IDE disks, NE2000/PCnet/RTL8139/e1000 NICs), because that is what the installers understand. Some guests can then move to **virtio** disks and NICs for better performance. The catalog's **VirtIO drivers** column and filter show which ones, with the driver release that was measured.

## Results

The table is generated from `profiles.json` by `tools/gen-profile-docs.py`.

| State | Meaning |
|---|---|
| Works | Measured in the lab: network and/or disk work with the listed driver release |
| Partly works | One of network or disk works; the detail says which |
| No drivers | No virtio drivers exist for that OS or release |
| Not tested | Drivers may exist but were not measured |

[VirtIO matrix](virtio-matrix.md) (one row per profile, best first).

Summary:

- **Windows XP x86**: virtio-win **0.1.173** (`xp\x86`): NetKVM and viostor both work.
- **Windows 7 / Vista / 2008** (measured on 7 SP1 x86): virtio-win **0.1.173** (`w7\x86`): NetKVM and viostor work.
- **Windows Server 2003 R2 x64**: virtio-win **0.1.173** (`2k3\amd64`): NetKVM works (unsigned driver, "Continue Anyway"); viostor fails with Code 39, so keep disks on IDE.
- **Haiku R1/beta6, MINIX 3.3.0, HelenOS 0.14.1**: drivers built in.
- **OpenIndiana, OpenVMS x86 V9.2-x**: built in per the vendor, not measured here.
- **DOS, Windows 3.x/9x/NT 3.51/NT 4/2000, OS/2, NetWare, SCO, old Solaris, BeOS, OPENSTEP, QNX, old Linux and BSD, KolibriOS, Syllable, TempleOS**: no virtio drivers.

0.1.173 is the release measured here. It still carries `xp` and `2k3` driver folders, which later virtio-win releases no longer include, so use it (not the latest) for XP and Server 2003. Download the ISO from the Fedora virtio-win archive (`https://fedorapeople.org/groups/virt/virtio-win/direct-downloads/archive-virtio/`) and import it on the Media tab.

## Switching a Windows guest to virtio

The safe order is: install the drivers while the guest still boots from IDE, prove them on a second disk and NIC, then switch.

1. **Install the OS** with its profile (IDE root, rtl8139 or e1000).
2. **Attach the virtio-win ISO** as the CD (Morpheus Reconfigure, or `virsh change-media <vm> hdc <virtio-win.iso> --update --live`).
3. **Add a virtio test disk and switch the NIC to virtio.** Edit the overlay: set `"nicModel": "virtio"`. Add a small extra data volume on the virtio bus in Morpheus (or by hand). Power the VM off and on.
4. **Install the drivers.**
   - XP / 2003: the Found New Hardware wizard appears for each device. Point it at the CD folder for the OS and architecture (`xp\x86`, `2k3\amd64`, ...). Accept the unsigned-driver warning on 2003.
   - Windows 7 / 2008: from an elevated command prompt, `pnputil -i -a D:\NetKVM\w7\x86\*.inf` and `pnputil -i -a D:\viostor\w7\x86\*.inf`, and accept the Red Hat publisher prompt.
5. **Check**: the NIC gets a DHCP address and pings out; the virtio test disk shows in Disk Management or DiskPart.
6. **Move the boot disk** (only where viostor works): with the driver installed and loading at boot, change the root volume's bus to virtio. Keep a snapshot first.

Undo: set `nicModel` back to the profile's value, press Re-apply and power cycle.

## Open-source guests

Haiku, MINIX 3 and HelenOS detect virtio devices out of the box: set `nicModel: "virtio"` and/or put an extra disk on virtio. For the root disk, provision with `rootBus` IDE first, install, then change the bus.
