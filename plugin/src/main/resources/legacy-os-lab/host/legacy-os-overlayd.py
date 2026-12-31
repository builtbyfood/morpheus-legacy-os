#!/usr/bin/env python3
"""legacy-os-overlayd: re-apply Legacy OS Lab hardware overlays after Morpheus redefines a VM.

Morpheus 9.1.2 rebuilds an HVM domain from its own model on most Reconfigures
(virsh undefine + define). Hardware it has no field for (IDE CD-ROM, ISA NICs,
Cirrus, Sound Blaster, old CPU models, Hyper-V/HPET/ACPI off) is lost. This
daemon listens for libvirt DEFINED events and, for any domain that has an
overlay file, rewrites the persistent definition to match the overlay.

Overlay files: <dir>/<domain-uuid>.json, searched in OVERLAY_DIRS (first hit wins).
A shared-datastore directory lets the overlay follow the VM between hosts.

Since 0.4.0 the overlay is also put into Morpheus's own file before it is defined.
A rebuild writes <kvm dir>/<vm>/<vm>.tmp.xml and defines it from there about 0.1 s
later. Injector edits that file in between, so the first definition is already
right and a quick start cannot boot the stock hardware. The DEFINED event path is
unchanged and stays as the fallback. Create NO_INJECT to turn injection off.

Safety rules:
- A file is only edited when this exact overlay was already defined for this VM by
  libvirt, and when libvirt accepts the edited XML. Morpheus undefines the VM
  before it defines the file, so a file that libvirt refuses would lose the VM.
- Only domains with an overlay file are touched.
- Only the elements the overlay names are changed.
- An overlay that would change nothing triggers no define (no event loop).
- Any error leaves the domain as Morpheus defined it and is logged.
"""
import ctypes
import glob
import hashlib
import json
import logging
import os
import struct
import sys
import threading
import time
import xml.etree.ElementTree as ET

import libvirt

VERSION = "0.4.0-test1"

OVERLAY_DIRS = ["/etc/legacy-os-lab/overlays", "/mnt/*/legacy-os-lab/overlays"]
STATUS_DIR = "/run/legacy-os-lab"
QEMU_NS = "http://libvirt.org/schemas/domain/qemu/1.0"
ET.register_namespace("qemu", QEMU_NS)
# Without this ElementTree writes Morpheus's block back with the prefix ns0.
ET.register_namespace("morpheus", "https://www.morpheusdata.com")

KVM_DIRS = ["/var/morpheus/kvm/vms", "/var/morpheus/kvm/local"]
NO_INJECT = "/etc/legacy-os-lab/no-inject"

log = logging.getLogger("legacy-os-overlayd")


def find_overlay(uuid):
    for pattern in OVERLAY_DIRS:
        for d in sorted(glob.glob(pattern)):
            p = os.path.join(d, "%s.json" % uuid)
            if os.path.isfile(p):
                return p
    return None


def _strip_address(el):
    for a in el.findall("address"):
        el.remove(a)


def apply_overlay(root, ov):
    """Mutate the domain tree per the overlay. Return a list of change notes."""
    changes = []
    devices = root.find("devices")

    # --- features: hyperv / acpi / hpet ------------------------------------
    feats = root.find("features")
    if ov.get("hyperv") is False and feats is not None and feats.find("hyperv") is not None:
        feats.remove(feats.find("hyperv"))
        changes.append("hyperv removed")
    if ov.get("acpi") is False and feats is not None and feats.find("acpi") is not None:
        feats.remove(feats.find("acpi"))
        changes.append("acpi removed")
    if ov.get("apic") is False and feats is not None and feats.find("apic") is not None:
        feats.remove(feats.find("apic"))
        changes.append("apic removed")

    # --- clock -------------------------------------------------------------
    clock = root.find("clock")
    if clock is not None:
        if ov.get("clockOffset") and clock.get("offset") != ov["clockOffset"]:
            clock.set("offset", ov["clockOffset"])
            changes.append("clock offset=%s" % ov["clockOffset"])
        drop = []
        if ov.get("hyperv") is False:
            drop.append("hypervclock")
        if ov.get("hpet") is False:
            drop.append("hpet")
        if ov.get("kvmclock") is False:
            drop.append("kvmclock")
        for t in list(clock.findall("timer")):
            if t.get("name") in drop and t.get("present") != "no":
                t.set("present", "no")
                changes.append("timer %s off" % t.get("name"))

    # --- memory hotplug -------------------------------------------------------
    # Morpheus sets <maxMemory slots=..> of ~30 GB. Old CPU models have 32
    # physical address bits, so QEMU refuses to start ("phys-bits too low").
    # Measured 2026-12-12 with cpuModel=pentium on 9.1.2.
    if ov.get("memoryHotplug") is False or (ov.get("cpuModel") and ov.get("memoryHotplug") is not True):
        mm = root.find("maxMemory")
        if mm is not None:
            root.remove(mm)
            changes.append("memory hotplug removed")

    # --- cpu model -----------------------------------------------------------
    if ov.get("cpuModel"):
        cpu = root.find("cpu")
        if cpu is not None:
            model = cpu.find("model")
            want = ov["cpuModel"]
            if model is None or model.text != want or cpu.get("mode") != "custom":
                numa = cpu.find("numa")
                for child in list(cpu):
                    cpu.remove(child)
                cpu.attrib.clear()
                cpu.set("mode", "custom")
                cpu.set("match", "exact")
                cpu.set("check", "none")
                m = ET.SubElement(cpu, "model")
                m.set("fallback", "allow")
                m.text = want
                for feat in ov.get("cpuFeaturesOff", []):
                    f = ET.SubElement(cpu, "feature")
                    f.set("policy", "disable")
                    f.set("name", feat)
                if numa is not None:
                    cpu.append(numa)
                changes.append("cpu model=%s" % want)

    # --- vCPU count ------------------------------------------------------------
    # Morpheus 9.1.2 emits <vcpu>32</vcpu> with current=N and a NUMA cell over
    # cpus 0-31; old kernels (QNX 4, Solaris 2.x, BeOS, OPENSTEP) see the extra
    # slots and hang. "vcpus": 1 sets the slot count and the NUMA cell to match.
    if ov.get("vcpus"):
        n = int(ov["vcpus"])
        vc = root.find("vcpu")
        if vc is not None and (vc.text != str(n) or vc.get("current")):
            vc.text = str(n)
            vc.attrib.pop("current", None)
            changes.append("vcpus=%d" % n)
        cpu = root.find("cpu")
        want = "0" if n == 1 else "0-%d" % (n - 1)
        for cell in (cpu.findall("./numa/cell") if cpu is not None else []):
            if cell.get("cpus") != want:
                cell.set("cpus", want)
                changes.append("numa cpus=%s" % want)
        topo = cpu.find("topology") if cpu is not None else None
        if topo is not None:
            cpu.remove(topo)
            changes.append("cpu topology removed")

    # --- accelerator / instruction counting -----------------------------------
    # Windows 95 stops with "Windows protection error" (IOS) on fast CPUs.
    # Software emulation with a fixed instruction rate gets past it:
    # "accel": "tcg" plus "qemuArgs": ["-icount", "shift=4,sleep=on"] (measured 2026-12-14 on
    # QEMU 10.2.1: OSR2 boots to the desktop; under KVM, or TCG without
    # icount, the IOS error stays).
    if ov.get("accel") == "tcg" and root.get("type") != "qemu":
        root.set("type", "qemu")
        changes.append("accel tcg")

    if devices is None:
        return changes

    # --- disk I/O mode ---------------------------------------------------------
    # BIOS (SeaBIOS int13 PIO) reads of an IDE disk hang with BSY set when the
    # image sits on NFS with io=io_uring + cache=none (measured on QEMU 10.2.1:
    # XP's first boot from disk never left the BIOS). "diskIo": "threads" drops
    # io=io_uring so QEMU uses its thread pool.
    if ov.get("diskIo"):
        want = ov["diskIo"]
        for drv in devices.findall("./disk/driver"):
            cur = drv.get("io")
            if want == "threads" and cur not in (None, "threads"):
                drv.set("io", "threads")
                changes.append("disk io %s -> threads" % cur)
            elif want not in ("threads",) and cur != want:
                drv.set("io", want)
                changes.append("disk io -> %s" % want)

    # --- CD-ROM bus ----------------------------------------------------------
    if ov.get("cdromBus"):
        bus = ov["cdromBus"]
        prefix = "hd" if bus == "ide" else "sd"
        names = [prefix + ch for ch in ("cdefgh" if bus == "ide" else "bcdefgh")]
        moving = []
        used = set()
        for disk in devices.findall("disk"):
            tgt = disk.find("target")
            if tgt is None:
                continue
            if disk.get("device") == "cdrom" and tgt.get("bus") != bus:
                moving.append((disk, tgt))
            else:
                used.add(tgt.get("dev"))
        # A CD that already has a usable name keeps it: Morpheus addresses the CD by
        # that name (a snapshot fails with "no disk named 'hdc'" otherwise).
        chosen = {}
        for i, (disk, tgt) in enumerate(moving):
            if tgt.get("dev") in names and tgt.get("dev") not in used:
                chosen[i] = tgt.get("dev")
                used.add(chosen[i])
        for i, (disk, tgt) in enumerate(moving):
            dev = chosen.get(i) or next((n for n in names if n not in used), None)
            if dev is None:
                continue
            used.add(dev)
            tgt.set("bus", bus)
            tgt.set("dev", dev)
            _strip_address(disk)
            changes.append("cdrom -> %s %s" % (bus, dev))

    # --- SCSI controller model ------------------------------------------------
    # "scsiModel": "am53c974" (AMD PCscsi, driver in NEXTSTEP 3.3 Additional
    # Drivers) or "lsilogic" (QEMU lsi53c895a). Applies to every SCSI
    # controller; adds one when a disk is on the SCSI bus and none exists.
    if ov.get("scsiModel"):
        want = ov["scsiModel"]
        ctrls = [c for c in devices.findall("controller") if c.get("type") == "scsi"]
        if not ctrls and any(t.get("bus") == "scsi" for t in devices.findall("./disk/target")):
            c = ET.SubElement(devices, "controller")
            c.set("type", "scsi")
            c.set("index", "0")
            ctrls = [c]
        for c in ctrls:
            if c.get("model") != want:
                c.set("model", want)
                _strip_address(c)
                changes.append("scsi controller -> %s" % want)

    # --- CD-ROM slot -----------------------------------------------------------
    # "cdromTarget": "hdd" puts the first CD-ROM on the IDE secondary slave.
    # OPENSTEP 4.2 needs this (community recipe, measured 2026-12-14): with the
    # CD on the secondary master the patched boot CD stops at vfs_mountroot.
    if ov.get("cdromTarget"):
        want = ov["cdromTarget"]
        for disk in devices.findall("disk"):
            if disk.get("device") != "cdrom":
                continue
            tgt = disk.find("target")
            if tgt is not None and tgt.get("dev") != want:
                tgt.set("dev", want)
                if want.startswith("hd"):
                    tgt.set("bus", "ide")
                _strip_address(disk)
                changes.append("cdrom target -> %s" % want)
            break

    # --- floppy drive (fda on the ISA floppy controller) -----------------------
    # "floppy": {"file": "/path/disk1.img", "boot": true}; {"file": null} removes it.
    if "floppy" in ov:
        fl = ov.get("floppy") or {}
        want = fl.get("file")
        disk = None
        for d in devices.findall("disk"):
            if d.get("device") == "floppy":
                disk = d
                break
        if not want:
            if disk is not None:
                devices.remove(disk)
                changes.append("floppy removed")
        else:
            if disk is None:
                disk = ET.SubElement(devices, "disk")
                disk.set("type", "file")
                disk.set("device", "floppy")
                drv = ET.SubElement(disk, "driver")
                drv.set("name", "qemu")
                drv.set("type", "raw")
                ET.SubElement(disk, "source").set("file", want)
                tgt = ET.SubElement(disk, "target")
                tgt.set("dev", "fda")
                tgt.set("bus", "fdc")
                if fl.get("readonly", True):
                    ET.SubElement(disk, "readonly")
                changes.append("floppy added %s" % os.path.basename(want))
            else:
                src = disk.find("source")
                if src is None:
                    src = ET.SubElement(disk, "source")
                if src.get("file") != want:
                    src.attrib.clear()
                    src.set("file", want)
                    changes.append("floppy media %s" % os.path.basename(want))
            # boot order: floppy first when asked, everything else shifted down
            fb = disk.find("boot")
            if fl.get("boot"):
                if fb is None or fb.get("order") != "1":
                    others = [b for d in devices if d is not disk for b in d.findall("boot")]
                    if any(b.get("order") == "1" for b in others):
                        for b in others:
                            try:
                                b.set("order", str(int(b.get("order", "0")) + 1))
                            except ValueError:
                                pass
                    if fb is None:
                        fb = ET.SubElement(disk, "boot")
                    fb.set("order", "1")
                    os_el = root.find("os")
                    if os_el is not None:
                        for b in os_el.findall("boot"):
                            os_el.remove(b)
                    changes.append("boot from floppy")
            elif fb is not None:
                disk.remove(fb)
                changes.append("floppy boot off")

    # --- NIC model -----------------------------------------------------------
    if ov.get("nicModel"):
        want = ov["nicModel"]
        for iface in devices.findall("interface"):
            m = iface.find("model")
            if m is None:
                m = ET.SubElement(iface, "model")
            if m.get("type") != want:
                m.set("type", want)
                _strip_address(iface)
                changes.append("nic model=%s" % want)
            # options virtio-only; drop driver queues etc.
            drv = iface.find("driver")
            if drv is not None and want != "virtio":
                iface.remove(drv)

    # --- video ---------------------------------------------------------------
    if ov.get("videoModel"):
        want = ov["videoModel"]
        for video in devices.findall("video"):
            m = video.find("model")
            if m is not None and m.get("type") != want:
                m.attrib.clear()
                m.set("type", want)
                if want in ("vga", "cirrus"):
                    m.set("vram", str(ov.get("videoVramKiB", 16384)))
                m.set("heads", "1")
                m.set("primary", "yes")
                _strip_address(video)
                changes.append("video=%s" % want)

    # --- sound ---------------------------------------------------------------
    if "soundModel" in ov:
        want = ov["soundModel"]
        sounds = devices.findall("sound")
        have = sounds[0].get("model") if sounds else None
        if have != want:
            for s in sounds:
                devices.remove(s)
            if want:
                s = ET.SubElement(devices, "sound")
                s.set("model", want)
                aud = devices.find("audio")
                if aud is not None:
                    a = ET.SubElement(s, "audio")
                    a.set("id", aud.get("id", "1"))
            changes.append("sound=%s" % (want or "none"))

    # --- USB tablet (some DOS mouse drivers prefer PS/2 only) ------------------
    if ov.get("usbTablet") is False:
        for inp in list(devices.findall("input")):
            if inp.get("type") == "tablet":
                devices.remove(inp)
                changes.append("usb tablet removed")

    # --- extra qemu args (ISA devices libvirt cannot model, e.g. ne2k_isa) -----
    args = ov.get("qemuArgs") or []
    if args:
        tag = "{%s}commandline" % QEMU_NS
        cl = root.find(tag)
        current = [a.get("value") for a in cl.findall("{%s}arg" % QEMU_NS)] if cl is not None else []
        if current[-len(args):] != args:
            if cl is None:
                cl = ET.SubElement(root, tag)
            for a in args:
                e = ET.SubElement(cl, "{%s}arg" % QEMU_NS)
                e.set("value", a)
            changes.append("qemu args %s" % " ".join(args))

    # --- fixed CHS geometry on the root disk (measured 2026-12-14: NetWare 3.12
    # IDE.DSK corrupts volumes on a BIOS-translated disk; 1024/16/63 trans none fixes it)
    geo = ov.get("diskGeometry")
    if geo:
        disks = [d for d in devices.findall("disk") if d.get("device") == "disk"]
        if disks:
            d = disks[0]
            want = {k: str(geo[k]) for k in ("cyls", "heads", "secs") if k in geo}
            want["trans"] = str(geo.get("trans", "none"))
            g = d.find("geometry")
            if g is None or dict(g.attrib) != want:
                if g is not None:
                    d.remove(g)
                g = ET.Element("geometry", want)
                d.insert(0, g)
                changes.append("disk geometry %s/%s/%s" % (want.get("cyls"), want.get("heads"), want.get("secs")))

    # --- ISA NIC (nicModel ne2k_isa): move the libvirt NIC onto the ISA bus with
    # qemu:override, keeping the Morpheus network, VLAN and MAC (measured 2026-12-14, NetWare 3.12)
    if ov.get("nicModel") == "ne2k_isa":
        isa = ov.get("isaNic") or {}
        props = [("bus", "string", "isa.0"), ("addr", "remove", None),
                 ("iobase", "unsigned", str(isa.get("iobase", 768))),
                 ("irq", "unsigned", str(isa.get("irq", 10)))]
        otag = "{%s}override" % QEMU_NS
        ov_el = root.find(otag)
        have = None
        if ov_el is not None:
            for dv in ov_el.findall("{%s}device" % QEMU_NS):
                if dv.get("alias") == "net0":
                    have = dv
        if have is None:
            if ov_el is None:
                ov_el = ET.SubElement(root, otag)
            have = ET.SubElement(ov_el, "{%s}device" % QEMU_NS, {"alias": "net0"})
            fe = ET.SubElement(have, "{%s}frontend" % QEMU_NS)
            for name, typ, val in props:
                p = ET.SubElement(fe, "{%s}property" % QEMU_NS, {"name": name, "type": typ})
                if val is not None:
                    p.set("value", val)
            changes.append("isa nic override iobase=%s irq=%s" % (props[2][2], props[3][2]))

    return changes


def overlay_hash(ov):
    return hashlib.sha256(json.dumps(ov, sort_keys=True).encode()).hexdigest()


class Injector(threading.Thread):
    """Edit Morpheus's <vm>.tmp.xml between its write and the define."""

    CLOSE_WRITE = 0x8
    NEW_ENTRY = 0x100 | 0x80   # IN_CREATE | IN_MOVED_TO
    OVERFLOW = 0x4000
    IGNORED = 0x8000
    ONLYDIR = 0x1000000

    def __init__(self, daemon):
        super().__init__(name="injector", daemon=True)
        self.d = daemon
        self.libc = ctypes.CDLL(None, use_errno=True)
        self.fd = self.libc.inotify_init1(0o2000000)  # IN_CLOEXEC
        if self.fd < 0:
            raise OSError(ctypes.get_errno(), "inotify_init1")
        self.conn = libvirt.open(daemon.uri)  # own connection: never waits for a define
        self.watches = {}  # wd -> (path, is_parent)

    def watch(self, path, parent):
        mask = self.NEW_ENTRY if parent else self.CLOSE_WRITE
        wd = self.libc.inotify_add_watch(self.fd, os.fsencode(path), mask | self.ONLYDIR)
        if wd >= 0:
            self.watches[wd] = (path, parent)
        elif parent:
            log.info("inject: %s not watched: %s", path, os.strerror(ctypes.get_errno()))

    def scan(self):
        for base in KVM_DIRS:
            if not os.path.isdir(base):
                continue
            self.watch(base, True)
            for e in os.scandir(base):
                if e.is_dir(follow_symlinks=False):
                    self.watch(e.path, False)

    def run(self):
        while True:
            try:
                buf = os.read(self.fd, 65536)
                off = 0
                while off < len(buf):
                    wd, mask, _, n = struct.unpack_from("iIII", buf, off)
                    name = os.fsdecode(buf[off + 16:off + 16 + n].rstrip(b"\0"))
                    off += 16 + n
                    if mask & self.OVERFLOW:
                        self.scan()
                        continue
                    if mask & self.IGNORED:
                        self.watches.pop(wd, None)
                        continue
                    path, parent = self.watches.get(wd, (None, False))
                    if path is None:
                        continue
                    if parent:
                        sub = os.path.join(path, name)
                        if os.path.isdir(sub) and not os.path.islink(sub):
                            self.watch(sub, False)
                            # the file may have been written before the watch was set
                            self.handle(sub, name + ".tmp.xml")
                    else:
                        self.handle(path, name)
            except Exception as e:  # the fallback still covers the VM
                log.error("inject: %s: %s", type(e).__name__, e)
                time.sleep(0.05)

    def handle(self, folder, name):
        vm = os.path.basename(folder)
        if name != vm + ".tmp.xml" or os.path.exists(NO_INJECT):
            return
        path = os.path.join(folder, name)
        t0 = time.monotonic()
        try:
            before = os.lstat(path)
            with open(path, "rb") as fh:
                root = ET.fromstring(fh.read())
        except FileNotFoundError:
            return
        except ET.ParseError as e:
            log.info("inject %s: file not readable as XML, left alone: %s", vm, e)
            return
        uuid = (root.findtext("uuid") or "").strip().lower()
        if root.tag != "domain" or not uuid or "/" in uuid or root.findtext("name") != vm:
            return
        overlay = find_overlay(uuid)
        if not overlay:
            return
        tmp = os.path.join(folder, ".legacy-os-inject")
        try:
            with open(overlay) as fh:
                ov = json.load(fh)
            if self.d.proven.get(uuid) != overlay_hash(ov):
                log.info("inject %s: overlay not yet proven on this host, left to the fallback", vm)
                return
            changes = apply_overlay(root, ov)
            if not changes:
                return
            text = ET.tostring(root, encoding="unicode")
            self.conn.domainXMLToNative("qemu-argv", text, 0)  # raises if libvirt refuses it
            fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC | os.O_NOFOLLOW, 0o600)
            with os.fdopen(fd, "w", encoding="utf-8") as fh:
                fh.write(text + "\n")
                os.fchown(fh.fileno(), before.st_uid, before.st_gid)
                os.fchmod(fh.fileno(), before.st_mode & 0o777)
            now = os.lstat(path)  # raises when Morpheus has already deleted it
            if (now.st_ino, now.st_mtime_ns, now.st_size) != (before.st_ino, before.st_mtime_ns, before.st_size):
                log.info("inject %s: Morpheus wrote the file again, this copy dropped", vm)
                return
            os.replace(tmp, path)
            log.info("inject %s: %s in %.1f ms", vm, "; ".join(changes), (time.monotonic() - t0) * 1000)
        except FileNotFoundError:
            log.info("inject %s: too late, left to the fallback", vm)
        except Exception as e:
            log.error("inject %s: left alone: %s", vm, e)
        finally:
            try:
                os.unlink(tmp)
            except FileNotFoundError:
                pass


class Daemon:
    def __init__(self, uri="qemu:///system"):
        self.uri = uri
        self.proven = {}  # uuid -> hash of the overlay that libvirt accepted for it
        self.conn = None
        self.lock = threading.Lock()
        os.makedirs(STATUS_DIR, exist_ok=True)

    def write_status(self, uuid, status):
        try:
            with open(os.path.join(STATUS_DIR, "%s.json" % uuid), "w") as fh:
                json.dump(status, fh)
        except OSError:
            pass

    def reconcile(self, dom, reason):
        uuid = dom.UUIDString()
        path = find_overlay(uuid)
        if not path:
            return
        with self.lock:
            try:
                with open(path) as fh:
                    ov = json.load(fh)
                xml = dom.XMLDesc(libvirt.VIR_DOMAIN_XML_INACTIVE | libvirt.VIR_DOMAIN_XML_SECURE)
                root = ET.fromstring(xml)
                changes = apply_overlay(root, ov)
                status = {"uuid": uuid, "name": dom.name(), "overlay": path, "reason": reason,
                          "time": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()), "changes": changes,
                          "daemon": VERSION}
                if changes:
                    t0 = time.monotonic()
                    self.conn.defineXML(ET.tostring(root, encoding="unicode"))
                    status["defineMs"] = int((time.monotonic() - t0) * 1000)
                    status["restartNeeded"] = bool(dom.isActive())
                    log.info("%s (%s): applied %s in %d ms%s", dom.name(), reason, "; ".join(changes),
                             status["defineMs"], " (running: restart needed)" if status["restartNeeded"] else "")
                else:
                    status["restartNeeded"] = False
                self.proven[uuid] = overlay_hash(ov)
                self.write_status(uuid, status)
            except Exception as e:  # never leave the daemon dead over one VM
                self.proven.pop(uuid, None)
                log.error("%s (%s): overlay not applied: %s", dom.name(), reason, e)
                self.write_status(uuid, {"uuid": uuid, "error": str(e), "reason": reason})

    def on_lifecycle(self, conn, dom, event, detail, opaque):
        if event == libvirt.VIR_DOMAIN_EVENT_DEFINED:
            self.reconcile(dom, "defined")

    def run(self):
        libvirt.virEventRegisterDefaultImpl()
        self.conn = libvirt.open(self.uri)
        self.conn.domainEventRegisterAny(None, libvirt.VIR_DOMAIN_EVENT_ID_LIFECYCLE, self.on_lifecycle, None)
        for dom in self.conn.listAllDomains():
            self.reconcile(dom, "startup")
        try:
            injector = Injector(self)
            injector.scan()
            injector.start()
            log.info("inject: watching %d folders", len(injector.watches))
        except Exception as e:  # injection is an extra: the event path works without it
            log.error("inject: off: %s", e)
        log.info("legacy-os-overlayd %s listening on %s", VERSION, self.uri)
        while True:
            libvirt.virEventRunDefaultImpl()


def main():
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s", stream=sys.stdout)
    if len(sys.argv) > 1 and sys.argv[1] in ("--once", "--apply"):
        # --once: every domain with an overlay. --apply <uuid>: one domain, then print its status.
        d = Daemon()
        d.conn = libvirt.open(d.uri)
        if sys.argv[1] == "--apply":
            uuid = sys.argv[2] if len(sys.argv) > 2 else ""
            try:
                dom = d.conn.lookupByUUIDString(uuid)
            except libvirt.libvirtError:
                print(json.dumps({"uuid": uuid, "error": "domain not defined on this host"}))
                return
            d.reconcile(dom, "apply")
            try:
                with open(os.path.join(STATUS_DIR, "%s.json" % uuid)) as fh:
                    print(fh.read())
            except OSError:
                print(json.dumps({"uuid": uuid, "error": "no overlay for this domain"}))
            return
        for dom in d.conn.listAllDomains():
            d.reconcile(dom, "once")
        return
    if len(sys.argv) > 1 and sys.argv[1] == "--version":
        print(VERSION)
        return
    Daemon().run()


if __name__ == "__main__":
    main()
