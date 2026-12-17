package com.morpheusdata.legacyoslab

import groovy.json.JsonOutput
import groovy.util.logging.Slf4j

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Everything the page does. Morpheus REST calls go through MorpheusApi; host work goes through
 * HostRunner (Morpheus agent execution requests).
 *
 * Measured on 9.1.2.1 (test lab, 2026-12-12) and relied on here:
 *  - layout "Single HVM" (instance type mvm), config.resourcePoolId is required (else NPE on serverGroup)
 *  - config.machineType i440fx -> pc-i440fx-<qemu>, survives Reconfigure
 *  - root volume on IDE via controllerMountPoint "-1:0:7:0" (controller type 7 = kvm-ide)
 *  - networkInterfaceTypeId 11 = e1000, 12 = rtl8139
 *  - the CD-ROM is always SATA and Hyper-V/HPET/Skylake CPU are always added: the overlay fixes those
 *  - server.uuid = libvirt domain UUID
 */
@Slf4j
class LabService {

    static final String OVERLAY_DIR = '/etc/legacy-os-lab/overlays'
    static final String DAEMON = '/usr/local/sbin/legacy-os-overlayd'
    static final Map<String, Integer> NIC_TYPE_IDS = [e1000: 11, rtl8139: 12]
    static final String IDE_ROOT = '-1:0:7:0'
    static final String SATA_ROOT = '-1:0:8:0'
    /** Image types Morpheus clones into the root volume (no CD-ROM); iso and raw floppies attach as removable media. */
    static final List<String> DISK_IMAGE_TYPES = ['qcow2', 'vmdk', 'vhd']
    static final List<String> MEDIA_EXT = ['.iso', '.img', '.ima', '.vfd', '.flp', '.qcow2', '.vmdk', '.vhd', '.vhdx', '.ova', '.raw']

    final Closure<MorpheusApi> api
    final HostRunner hosts
    final Catalog catalog
    final Closure<Map> settings
    final ExecutorService workers = Executors.newFixedThreadPool(3)
    final Map<String, Map> jobs = new ConcurrentHashMap<>()

    LabService(Closure<MorpheusApi> api, HostRunner hosts, Catalog catalog, Closure<Map> settings) {
        this.api = api; this.hosts = hosts; this.catalog = catalog; this.settings = settings
    }

    void stop() { workers.shutdownNow() }

    // ── context for the wizard ─────────────────────────────────────────────

    /** HVM clusters with their hosts, plus groups, plans and images. */
    Map context() {
        MorpheusApi a = api()
        List<Map> clusters = a.all('/api/clusters', 'clusters').findAll { ((it.type as Map)?.name as String)?.toUpperCase()?.contains('HVM') || ((it.type as Map)?.code as String)?.contains('mvm') }
        List<Map> outClusters = clusters.collect { Map c ->
            Long zoneId = ((c.zone ?: [:]) as Map).id as Long
            [id: c.id, name: c.name, zoneId: zoneId, siteId: ((c.site ?: [:]) as Map).id,
             hosts: ((c.servers ?: []) as List<Map>).collect { [id: it.id, name: it.name] }.sort { it.name }]
        }
        List<Long> zoneIds = outClusters.collect { it.zoneId as Long }.unique()
        Map networks = [:]
        zoneIds.each { Long z ->
            networks[z as String] = a.all("/api/networks?zoneId=${z}", 'networks').collect { [id: it.id, name: it.name] }.sort { it.name }
        }
        List<Map> groups = a.all('/api/groups', 'groups').collect { [id: it.id, name: it.name, zones: ((it.zones ?: []) as List<Map>).collect { it.id }] }
        Long ptId = mvmLayout(a).provisionTypeId as Long
        List<Map> plans = a.all("/api/service-plans?provisionTypeId=${ptId ?: 22}", 'servicePlans')
                .findAll { it.active != false }
                .collect { [id: it.id, name: it.name, memoryMB: ((it.maxMemory ?: 0) as Long).intdiv(1048576), cores: it.maxCores, custom: it.customMaxMemory == true] }
        List<Map> images = a.all('/api/virtual-images?filterType=User', 'virtualImages')
                .collect { [id: it.id, name: it.name, imageType: it.imageType, osType: ((it.osType ?: [:]) as Map).code, status: it.status] }
                .sort { it.name?.toString()?.toLowerCase() }
        [clusters: outClusters, networks: networks, groups: groups, plans: plans, images: images]
    }

    private static Map cachedLayout
    Map mvmLayout(MorpheusApi a) {
        if (cachedLayout) return cachedLayout
        Map it = (a.get('/api/library/instance-types?code=mvm').instanceTypes as List<Map>)?.find { it.code == 'mvm' }
        Map lay = ((it?.instanceTypeLayouts ?: []) as List<Map>).find { (it.name as String)?.startsWith('Single') } ?: ((it?.instanceTypeLayouts ?: []) as List<Map>)[0]
        if (!lay) throw new IllegalStateException('instance type "mvm" with a Single HVM layout was not found')
        Map full = (a.get("/api/library/layouts/${lay.id}").instanceTypeLayout ?: [:]) as Map
        cachedLayout = [id: lay.id, provisionTypeId: ((full.provisionType ?: [:]) as Map).id ?: 22]
        cachedLayout
    }

    // ── provision ──────────────────────────────────────────────────────────

    /**
     * p: profile, name, clusterId, hostId, siteId, networkId, imageId, planId?, memoryMB?, diskGB?, nicType?
     * Creates the instance powered off, waits for its domain, writes the overlay and starts it.
     */
    Map provision(Map p) {
        Map prof = catalog.get(p.profile as String)
        if (!prof) return [error: "unknown profile ${p.profile}".toString()]
        String name = (p.name as String)?.trim()
        if (!name || !(name ==~ /[A-Za-z0-9][A-Za-z0-9-]{0,62}/)) return [error: 'name: letters, digits and dashes, up to 63 characters']
        MorpheusApi a = api()
        Map nat = (prof.native ?: [:]) as Map
        Map cl = context().clusters.find { (it.id as Long) == (p.clusterId as Long) } as Map
        if (!cl) return [error: 'pick an HVM cluster']
        Long hostId = (p.hostId ?: cl.hosts[0]?.id) as Long
        if (!cl.hosts.any { (it.id as Long) == hostId }) return [error: 'host is not in that cluster']
        Map layout = mvmLayout(a)
        Map pool = ((a.get("/api/options/zonePools?zoneId=${cl.zoneId}&layoutId=${layout.id}").data ?: []) as List<Map>)
                .find { it.type == 'mvm-cluster' && it.name == cl.name } ?:
                ((a.get("/api/options/zonePools?zoneId=${cl.zoneId}&layoutId=${layout.id}").data ?: []) as List<Map>).find { it.value }
        if (!pool) return [error: 'no resource pool for that cluster']

        int memMB = (p.memoryMB ?: nat.memoryMB ?: 512) as int
        int diskGB = (p.diskGB ?: nat.diskGB ?: 8) as int
        int cores = (nat.cores ?: 1) as int
        String nicType = (p.nicType ?: nat.nicType ?: 'rtl8139') as String
        Map plan = pickPlan(a, layout.provisionTypeId as Long, p.planId as Long, memMB, cores)

        Map body = [
            zoneId: cl.zoneId,
            instance: [name: name, site: [id: (p.siteId ?: cl.siteId) as Long], type: 'mvm', instanceType: [code: 'mvm'],
                       layout: [id: layout.id], plan: [id: plan.id], instanceContext: 'production',
                       description: "Legacy OS Lab: ${prof.name}".toString()],
            config: [poolProviderType: 'mvm', resourcePoolId: pool.value, kvmHostId: hostId, hostId: hostId,
                     imageId: p.imageId ? (p.imageId as Long) : null, noAgent: true, createUser: false, createBackup: false,
                     memoryDisplay: 'MB', uefi: nat.uefi == true, secureBoot: false, tpm: false,
                     machineType: nat.machineType ?: 'i440fx', attachVirtIODrivers: false],
            volumes: [[id: -1, rootVolume: true, name: 'root', size: diskGB, storageType: 1, datastoreId: 'auto',
                       controllerMountPoint: [ide: IDE_ROOT, sata: SATA_ROOT][(nat.rootBus ?: 'ide') as String]].findAll { it.value != null }],
            networkInterfaces: [[network: [id: p.networkId as Long], networkInterfaceTypeId: NIC_TYPE_IDS[nicType] ?: 12]],
        ]
        if (plan.custom) body.servicePlanOptions = [maxCores: cores, coresPerSocket: 1, maxMemory: memMB * 1048576L]
        if (!p.networkId) return [error: 'pick a network']
        String imgType = null
        if (p.imageId) imgType = ((a.get("/api/virtual-images/${p.imageId as Long}").virtualImage ?: [:]) as Map).imageType as String
        boolean diskBoot = imgType in DISK_IMAGE_TYPES
        if (nat.bootFrom == 'disk' && !diskBoot) return [error: "${prof.name} boots from a disk image (qcow2, vmdk or vhd), not an install CD: import its system disk on the Media tab and pick it as boot media".toString()]

        Map r = a.post('/api/instances', body)
        Map inst = (r.instance ?: [:]) as Map
        if (!inst.id) return [error: "provision failed: ${r.msg ?: r.errors ?: r}".toString()]
        Map overlay = [profile: prof.id, instanceId: inst.id] + ((prof.overlay ?: [:]) as Map)
        String jobId = "prov-${inst.id}".toString()
        Map job = [id: jobId, instanceId: inst.id, name: name, profile: prof.id, state: 'provisioning', log: ["instance ${inst.id} created (plan ${plan.name})".toString()]]
        if (diskBoot) job.log << "root volume is the ${imgType} disk image (no CD)".toString()
        if (nat.uefi == true) job.log << 'UEFI (OVMF, Secure Boot off)'
        boolean hostSide = nat.waitForMorpheus == false
        jobs[jobId] = job
        workers.submit({ finishProvision(job, inst.id as Long, overlay, hostSide) } as Runnable)
        [job: job]
    }

    static final String LAB_PLAN_CODE = 'legacy-os-lab'

    /** Setup checklist: media datastore, the Legacy OS Lab service plan. (Host helper status lives on its own tab.) */
    Map setupStatus() {
        MorpheusApi a = api()
        Map plan = labPlan(a)
        if (plan) plan = ((a.get("/api/service-plans/${plan.id}").servicePlan ?: plan) as Map)
        String ds = (settings().mediaDatastore ?: '').toString().trim()
        [mediaDatastore: ds ?: null,
         plan: plan ? [id: plan.id, name: plan.name, zones: ((plan.zones ?: []) as List<Map>).collect { it.name }] : null]
    }

    private Map labPlan(MorpheusApi a) {
        a.all('/api/service-plans?phrase=' + URLEncoder.encode('Legacy OS Lab', 'UTF-8'), 'servicePlans').find { it.code == LAB_PLAN_CODE } as Map
    }

    /** Create the "Legacy OS Lab" KVM service plan (16 MB to 4 GB RAM, 1-2 cores, 1-64 GB disk, custom sizes) on every HVM cluster's cloud. */
    Map createLabPlan() {
        MorpheusApi a = api()
        Map have = labPlan(a)
        if (have) return [plan: [id: have.id, name: have.name], created: false]
        Long ptId = mvmLayout(a).provisionTypeId as Long
        List<Long> zoneIds = context().clusters.collect { it.zoneId as Long }.findAll { it }.unique()
        Map sp = [name: 'Legacy OS Lab', code: LAB_PLAN_CODE,
                  description: 'Legacy OS Lab VMs: 16 MB to 4 GB RAM, 1-2 cores. Created by the Legacy OS Lab plugin.',
                  provisionType: [id: ptId ?: 22], maxCores: 1, coresPerSocket: 1, maxMemory: 64L * 1048576L, maxStorage: 8L * 1073741824L,
                  customCores: true, customMaxMemory: true, customMaxStorage: true, customMaxDataStorage: true, addVolumes: true,
                  visibility: 'public', sortOrder: 0, priceSets: [],
                  config: [storageSizeType: 'gb', memorySizeType: 'mb',
                           ranges: [minMemory: 16L * 1048576L, maxMemory: 4096L * 1048576L, minStorage: '1', maxStorage: '64', minCores: '1', maxCores: '2']]]
        Map r = a.post('/api/service-plans', [servicePlan: sp])
        if (r.success == false) return [error: "could not create the plan: ${r.msg ?: r.errors}".toString()]
        Map plan = labPlan(a)
        if (!plan) return [error: 'the plan was not found after creating it']
        if (zoneIds) a.put("/api/service-plans/${plan.id}", [servicePlan: [zones: zoneIds.collect { [id: it] }]])
        [plan: [id: plan.id, name: plan.name], created: true]
    }

    private Map pickPlan(MorpheusApi a, Long ptId, Long wanted, int memMB, int cores) {
        List<Map> plans = a.all("/api/service-plans?provisionTypeId=${ptId}", 'servicePlans').findAll { it.active != false }
        if (wanted) {
            Map w = plans.find { (it.id as Long) == wanted }
            if (w) return [id: w.id, name: w.name, custom: w.customMaxMemory == true]
        }
        Map lab = plans.find { it.code == LAB_PLAN_CODE }
        if (lab) return [id: lab.id, name: lab.name, custom: lab.customMaxMemory == true]
        Map custom = plans.find { it.customMaxMemory == true && it.code == 'kvm-custom' } ?: plans.find { it.customMaxMemory == true && !(it.code as String)?.contains('gpu') }
        if (custom) return [id: custom.id, name: custom.name, custom: true]
        Map fit = plans.findAll { !(it.customMaxMemory) && ((it.maxMemory ?: 0) as Long) >= memMB * 1048576L }
                       .min { (it.maxMemory as Long) }
        if (!fit) throw new IllegalStateException('no service plan fits')
        [id: fit.id, name: fit.name, custom: false]
    }

    /**
     * hostSide: for guests without a Morpheus agent that Morpheus keeps in "provisioning / waiting for network"
     * (measured with OpenVMS x86 on 9.1.2.1). Instead of waiting for Morpheus to report running, wait until the
     * libvirt domain exists, power it off on the host, apply the overlay and start it there.
     */
    private void finishProvision(Map job, Long instanceId, Map overlay, boolean hostSide = false) {
        if (hostSide) { finishProvisionOnHost(job, instanceId, overlay); return }
        try {
            MorpheusApi a = api()
            Map inst = null
            long until = System.currentTimeMillis() + 30 * 60_000L
            while (System.currentTimeMillis() < until) {
                inst = (a.get("/api/instances/${instanceId}").instance ?: [:]) as Map
                String st = inst.status as String
                if (st in ['failed', 'denied', 'cancelled']) throw new IllegalStateException("instance status ${st}")
                if (st in ['running', 'stopped', 'suspended']) break
                sleep(5000)
            }
            job.log << "instance status ${inst?.status}".toString()
            Long serverId = ((inst?.servers ?: []) as List)[0] as Long
            Map srv = (a.get("/api/servers/${serverId}").server ?: [:]) as Map
            job.serverId = serverId; job.uuid = srv.uuid; job.hostId = ((srv.parentServer ?: [:]) as Map).id
            if (!job.uuid || !job.hostId) throw new IllegalStateException('server has no domain uuid or host yet')
            if (inst.status == 'running') {
                job.state = 'stopping'; job.log << 'stopping to apply the overlay'
                a.put("/api/instances/${instanceId}/stop", [:])
                waitStatus(a, instanceId, 'stopped', 300)
            }
            job.state = 'overlay'
            Map res = writeOverlay(job.uuid as String, job.hostId as Long, overlay)
            job.overlay = res
            if (res.error) throw new IllegalStateException("overlay: ${res.error}")
            job.log << "overlay applied: ${(res.status as Map)?.changes ?: res.status}".toString()
            job.state = 'starting'
            a.put("/api/instances/${instanceId}/start", [:])
            waitStatus(a, instanceId, 'running', 300)
            job.state = 'done'; job.log << 'running. Open the console to install.'
        } catch (Throwable e) {
            job.state = 'failed'; job.log << "${e.class.simpleName}: ${e.message}".toString()
            log.warn("legacy-os-lab provision ${instanceId}: ${e.message}")
        }
    }

    private void finishProvisionOnHost(Map job, Long instanceId, Map overlay) {
        try {
            MorpheusApi a = api()
            long until = System.currentTimeMillis() + 30 * 60_000L
            while (System.currentTimeMillis() < until) {
                Map inst = (a.get("/api/instances/${instanceId}").instance ?: [:]) as Map
                String st = inst.status as String
                if (st in ['failed', 'denied', 'cancelled']) throw new IllegalStateException("instance status ${st}")
                Long serverId = ((inst.servers ?: []) as List)[0] as Long
                if (serverId) {
                    Map srv = (a.get("/api/servers/${serverId}").server ?: [:]) as Map
                    Long hostId = ((srv.parentServer ?: [:]) as Map).id as Long
                    if (srv.uuid && hostId) {
                        Map d = hosts.run(hostId, "virsh domstate ${srv.uuid} 2>/dev/null", 60)
                        if (d.ok && (d.stdOut as String)?.trim()) {
                            job.serverId = serverId; job.uuid = srv.uuid; job.hostId = hostId
                            job.log << "domain defined (Morpheus status ${st})".toString()
                            break
                        }
                    }
                }
                sleep(5000)
            }
            if (!job.uuid) throw new IllegalStateException('the VM was not defined on a host in 30 minutes')
            job.state = 'stopping'; job.log << 'powering off on the host to apply the overlay'
            hosts.run(job.hostId as Long, "virsh destroy ${job.uuid} >/dev/null 2>&1 || true", 60)
            job.state = 'overlay'
            Map res = writeOverlay(job.uuid as String, job.hostId as Long, overlay)
            job.overlay = res
            if (res.error) throw new IllegalStateException("overlay: ${res.error}")
            job.log << "overlay applied: ${(res.status as Map)?.changes ?: res.status}".toString()
            job.state = 'starting'
            Map r = hosts.run(job.hostId as Long, "virsh start ${job.uuid}", 60)
            if (!r.ok) throw new IllegalStateException("start: ${r.stdErr ?: r.stdOut}")
            job.state = 'done'
            job.log << 'running (started on the host; Morpheus may keep showing "waiting for network" because the guest has no agent). Open the console.'
        } catch (Throwable e) {
            job.state = 'failed'; job.log << "${e.class.simpleName}: ${e.message}".toString()
            log.warn("legacy-os-lab provision ${instanceId}: ${e.message}")
        }
    }

    private static void waitStatus(MorpheusApi a, Long id, String want, int sec) {
        long until = System.currentTimeMillis() + sec * 1000L
        while (System.currentTimeMillis() < until) {
            if ((a.get("/api/instances/${id}").instance as Map)?.status == want) return
            sleep(3000)
        }
        throw new IllegalStateException("instance ${id} did not reach ${want}")
    }

    // ── overlays ───────────────────────────────────────────────────────────

    /** Writes the overlay on every host of the VM's cluster (VMs move) and applies it on the owning host. */
    Map writeOverlay(String uuid, Long ownerHostId, Map overlay) {
        if (!(uuid ==~ /[0-9a-fA-F-]{36}/)) return [error: 'bad uuid']
        List<Long> targets = clusterHostsOf(ownerHostId)
        String b = HostRunner.b64(JsonOutput.toJson(overlay))
        String path = "${OVERLAY_DIR}/${uuid}.json"
        Map out = [hosts: [:]]
        targets.each { Long h ->
            String sc = "set -e; mkdir -p ${OVERLAY_DIR}; echo ${b} | base64 -d > ${path}.tmp; mv ${path}.tmp ${path}; echo '{\"written\":true}'"
            if (h == ownerHostId) sc += "; [ -x ${DAEMON} ] || { echo '{\"error\":\"helper not installed on this host\"}'; exit 0; }; ${DAEMON} --apply ${uuid} | tail -n 1"
            Map r = hosts.runJson(h, sc, 120)
            out.hosts[h as String] = r.json ?: [error: r.stdErr ?: r.status]
            if (h == ownerHostId) {
                out.status = r.json
                if ((r.json as Map)?.error) out.error = (r.json as Map).error
                if (!r.ok && !out.error) out.error = r.stdErr ?: "exit ${r.exitCode}"
            }
        }
        out
    }

    List<Long> clusterHostsOf(Long hostId) {
        MorpheusApi a = api()
        Long cid = (((a.get("/api/servers/${hostId}").server ?: [:]) as Map).serverGroup as Map)?.id as Long
        if (!cid) return [hostId]
        List<Long> ids = (((a.get("/api/clusters/${cid}").cluster ?: [:]) as Map).servers as List<Map> ?: []).collect { it.id as Long }
        ids.contains(hostId) ? ids : ids + hostId
    }

    /** Lab VMs = instances that have an overlay on any HVM host (read through the agent). */
    Map vms() {
        Map ctx = context()
        List<Map> rows = []
        ctx.clusters.each { Map c ->
            c.hosts.each { Map h ->
                Map r = hosts.runJson(h.id as Long, statusScript(), 60)
                ((r.json?.vms ?: []) as List<Map>).each { Map v -> rows << (v + [hostId: h.id, hostName: h.name]) }
            }
        }
        // one row per uuid: the overlay is on every host; status lives where the VM ran
        Map<String, Map> byUuid = [:]
        rows.each { Map v ->
            Map cur = byUuid[v.uuid as String]
            if (!cur || (v.status && !cur.status) || v.defined) byUuid[v.uuid as String] = v
        }
        MorpheusApi a = api()
        List<Map> out = byUuid.values().collect { Map v ->
            Long iid = (v.overlay as Map)?.instanceId as Long
            Map inst = null
            if (iid) try { inst = (a.get("/api/instances/${iid}").instance ?: [:]) as Map } catch (Exception ignored) {}
            [uuid: v.uuid, profile: (v.overlay as Map)?.profile, instanceId: iid, name: inst?.name ?: v.name,
             instanceStatus: inst?.status, host: v.defined ? v.hostName : null, applied: v.status, overlay: v.overlay]
        }
        [vms: out.sort { it.name?.toString() }]
    }

    /** On a host: every overlay, whether its domain is defined here, and the last apply status. */
    static String statusScript() {
        '''python3 -I - <<'PY'
import glob, json, os, subprocess
out = []
for f in sorted(glob.glob("/etc/legacy-os-lab/overlays/*.json")):
    u = os.path.basename(f)[:-5]
    try: ov = json.load(open(f))
    except Exception as e: ov = {"error": str(e)}
    st = None
    try: st = json.load(open("/run/legacy-os-lab/%s.json" % u))
    except Exception: pass
    r = subprocess.run(["virsh", "domname", u], capture_output=True, text=True)
    out.append({"uuid": u, "overlay": ov, "status": st, "defined": r.returncode == 0, "name": r.stdout.strip() or None})
print(json.dumps({"vms": out}))
PY'''
    }

    Map reapply(Long instanceId) {
        MorpheusApi a = api()
        Map inst = (a.get("/api/instances/${instanceId}").instance ?: [:]) as Map
        Long serverId = ((inst.servers ?: []) as List)[0] as Long
        Map srv = (a.get("/api/servers/${serverId}").server ?: [:]) as Map
        Long hostId = ((srv.parentServer ?: [:]) as Map).id as Long
        Map cur = hosts.runJson(hostId, "cat ${OVERLAY_DIR}/${srv.uuid}.json 2>/dev/null || echo '{}'", 60).json as Map
        if (!cur) return [error: 'this instance has no overlay']
        writeOverlay(srv.uuid as String, hostId, cur) + [note: 'a running VM picks up the new hardware at its next power-off/on']
    }

    /**
     * Insert, swap or eject a floppy. imageId = a raw virtual image (<= 2.88 MB); null ejects.
     * The image file is read on the host under the "Virtual image folder on hosts" setting
     * (<folder>/<imageId>/<file>, the layout Morpheus uses on a file-share storage provider).
     * A running VM that already has a floppy drive gets the new disk live; adding the drive needs a power cycle.
     */
    static final Map<String, String> KEY_PLAIN = [' ': 'SPACE', '.': 'DOT', ',': 'COMMA', '/': 'SLASH', '-': 'MINUS', '=': 'EQUAL', ';': 'SEMICOLON',
            "'": 'APOSTROPHE', '`': 'GRAVE', '[': 'LEFTBRACE', ']': 'RIGHTBRACE', '\\': 'BACKSLASH', '\t': 'TAB', '\n': 'ENTER']
    static final Map<String, String> KEY_SHIFT = ['>': 'DOT', '<': 'COMMA', '?': 'SLASH', '_': 'MINUS', '+': 'EQUAL', ':': 'SEMICOLON', '"': 'APOSTROPHE',
            '~': 'GRAVE', '{': 'LEFTBRACE', '}': 'RIGHTBRACE', '|': 'BACKSLASH', '!': '1', '@': '2', '#': '3', '$': '4', '%': '5', '^': '6',
            '&': '7', '*': '8', '(': '9', ')': '0']

    /** virsh send-key names for one character (US layout), or null when it can't be typed. */
    static String keysFor(char c) {
        String ch = c as String
        if (ch ==~ /[a-z]/) return "KEY_${ch.toUpperCase()}"
        if (ch ==~ /[A-Z]/) return "KEY_LEFTSHIFT KEY_${ch}"
        if (ch ==~ /[0-9]/) return "KEY_${ch}"
        if (KEY_PLAIN[ch]) return "KEY_${KEY_PLAIN[ch]}"
        if (KEY_SHIFT[ch]) return "KEY_LEFTSHIFT KEY_${KEY_SHIFT[ch]}"
        null
    }

    /**
     * Types text into the VM's keyboard (QEMU send-key through the host's agent), one key every 0.15 s, so
     * product keys and commands don't have to be typed by hand in the console. US keyboard layout; tab and
     * newline become Tab and Enter. The text is not stored or logged by the plugin.
     */
    Map typeText(Long instanceId, String text, boolean enter) {
        if (text == null) text = ''
        if (text.length() > 1000) return [error: 'up to 1000 characters at a time']
        MorpheusApi a = api()
        Map inst = (a.get("/api/instances/${instanceId}").instance ?: [:]) as Map
        Long serverId = ((inst.servers ?: []) as List)[0] as Long
        if (!serverId) return [error: 'instance has no server yet']
        Map srv = (a.get("/api/servers/${serverId}").server ?: [:]) as Map
        Long hostId = ((srv.parentServer ?: [:]) as Map).id as Long
        String u = srv.uuid as String
        if (!(u ==~ /[0-9a-fA-F-]{36}/) || !hostId) return [error: 'no domain uuid or host']
        StringBuilder sc = new StringBuilder("set -e; virsh domstate ${u} | grep -q running || { echo 'the VM is not running' >&2; exit 3; }\n")
        int typed = 0; Set<String> skipped = [] as Set
        text.replace('\r', '').toCharArray().each { char c ->
            String k = keysFor(c)
            if (!k) { skipped << (c as String); return }
            sc << "virsh send-key ${u} ${k} >/dev/null; sleep 0.15\n"; typed++
        }
        if (enter) sc << "virsh send-key ${u} KEY_ENTER >/dev/null\n"
        sc << "echo done"
        Map r = hosts.run(hostId, sc.toString(), Math.max(60, (int) (typed * 0.6) + 60))
        if (!r.ok) return [error: (r.stdErr ?: r.status ?: 'send-key failed').toString().trim()]
        [typed: typed, enter: enter, skipped: skipped.collect { it == ' ' ? 'space' : it }]
    }

    Map setFloppy(Long instanceId, Long imageId, boolean boot) {
        MorpheusApi a = api()
        Map inst = (a.get("/api/instances/${instanceId}").instance ?: [:]) as Map
        Long serverId = ((inst.servers ?: []) as List)[0] as Long
        Map srv = (a.get("/api/servers/${serverId}").server ?: [:]) as Map
        Long hostId = ((srv.parentServer ?: [:]) as Map).id as Long
        String u = srv.uuid as String
        if (!(u ==~ /[0-9a-fA-F-]{36}/)) return [error: 'no domain uuid']
        Map cur = hosts.runJson(hostId, "cat ${OVERLAY_DIR}/${u}.json 2>/dev/null || echo '{}'", 60).json as Map
        if (!cur) return [error: 'this instance has no Legacy OS Lab overlay']
        String file = null
        if (imageId) {
            Map mr = mediaRoots(hostId)
            if (mr.error) return [error: "floppy: ${mr.error}".toString()]
            String root = mr.images as String
            if (!root) return [error: 'floppy: set "Virtual images folder" in the plugin settings (where your media storage provider keeps <image id>/<file> inside the media datastore)']
            String miss = folderMissing(hostId, root, 'images')
            if (miss) return [error: "floppy: ${miss}".toString()]
            Map r = hosts.run(hostId, "f=\$(ls -1 ${HostRunner.q(root + '/' + imageId)} 2>/dev/null | head -n 1); [ -n \"\$f\" ] && echo ${HostRunner.q(root + '/' + imageId)}/\$f", 60)
            file = ((r.stdOut ?: '') as String).readLines().find { it.startsWith('/') }?.trim()
            if (!file) return [error: "image ${imageId} not found under ${root} on host ${hostId}".toString()]
        }
        boolean hadFloppy = ((cur.floppy ?: [:]) as Map).file != null
        cur.floppy = file ? [file: file, boot: boot] : [file: null]
        Map res = writeOverlay(u, hostId, cur)
        if (res.error) return res
        String note
        if (inst.status == 'running') {
            if (file && hadFloppy) {
                Map r = hosts.run(hostId, "virsh change-media ${u} fda ${HostRunner.q(file)} --live --update 2>&1 || virsh change-media ${u} fda ${HostRunner.q(file)} --live --insert 2>&1", 60)
                note = r.ok ? 'disk changed in the running VM' : "live change failed: ${r.stdOut ?: r.stdErr}"
            } else if (!file && hadFloppy) {
                hosts.run(hostId, "virsh change-media ${u} fda --live --eject 2>&1", 60)
                note = 'ejected; the drive goes away at the next power off and on'
            } else {
                note = 'power the VM off and on to add the floppy drive'
            }
        } else {
            note = 'applied; start the VM'
        }
        res + [floppy: cur.floppy, note: note]
    }

    /** Remove the overlay of an instance (the VM keeps its current definition until Morpheus rebuilds it). */
    Map forget(Long instanceId) {
        MorpheusApi a = api()
        Map inst = (a.get("/api/instances/${instanceId}").instance ?: [:]) as Map
        Long serverId = ((inst.servers ?: []) as List)[0] as Long
        Map srv = (a.get("/api/servers/${serverId}").server ?: [:]) as Map
        Long hostId = ((srv.parentServer ?: [:]) as Map).id as Long
        String u = srv.uuid as String
        if (!(u ==~ /[0-9a-fA-F-]{36}/)) return [error: 'no domain uuid']
        clusterHostsOf(hostId).each { hosts.run(it, "rm -f ${OVERLAY_DIR}/${u}.json /run/legacy-os-lab/${u}.json", 60) }
        [removed: u]
    }

    // ── host helper ────────────────────────────────────────────────────────

    static final String HOST_STATUS = 'v=$(' + DAEMON + ' --version 2>/dev/null || echo none); a=$(systemctl is-active legacy-os-overlayd 2>/dev/null); n=$(ls ' + OVERLAY_DIR + '/*.json 2>/dev/null | wc -l); printf \'{"version":"%s","active":"%s","overlays":%s}\\n\' "$v" "$a" "$n"'

    static String daemonSource() {
        Catalog.getResourceAsStream('/legacy-os-lab/host/legacy-os-overlayd.py').getText('UTF-8')
    }

    static String bundledDaemonVersion() {
        (daemonSource() =~ /(?m)^VERSION\s*=\s*"([^"]+)"/).with { it.find() ? it.group(1) : '?' }
    }

    Map hostStatus() {
        List<Map> out = []
        context().clusters.each { Map c ->
            c.hosts.each { Map h ->
                Map r = hosts.runJson(h.id as Long, HOST_STATUS, 60)
                Map j = (r.json ?: [:]) as Map
                out << [id: h.id, name: h.name, cluster: c.name, ok: r.ok, error: r.ok ? null : (r.stdErr ?: r.status)] + j
            }
        }
        [hosts: out, bundled: bundledDaemonVersion()]
    }

    /** Install or update the helper on one host (or every HVM host when hostId is null), through the agent. */
    Map installHelper(Long hostId) {
        List<Map> targets = []
        context().clusters.each { Map c -> c.hosts.each { targets << it } }
        if (hostId) targets = targets.findAll { (it.id as Long) == hostId }
        if (!targets) return [error: 'no HVM host found']
        String script = installScript()
        Map res = [:]
        targets.each { Map h ->
            Map r = hosts.run(h.id as Long, script, 180)
            res[h.name as String] = [ok: r.ok, out: ((r.stdOut ?: '') as String).readLines().takeRight(6).join('\n'), err: r.stdErr]
        }
        [results: res, version: bundledDaemonVersion()]
    }

    static String installScript() {
        String b = HostRunner.b64(daemonSource())
        """set -e
command -v python3 >/dev/null || { echo 'python3 missing'; exit 1; }
python3 -I -c 'import libvirt' 2>/dev/null || { echo 'python3-libvirt missing: apt-get install -y python3-libvirt'; exit 1; }
mkdir -p ${OVERLAY_DIR} /usr/local/sbin
echo '${b}' | base64 -d > ${DAEMON}.new
python3 -I -m py_compile ${DAEMON}.new
mv ${DAEMON}.new ${DAEMON}
chmod 755 ${DAEMON}
cat > /etc/systemd/system/legacy-os-overlayd.service <<'UNIT'
[Unit]
Description=Legacy OS Lab overlay re-apply helper (Morpheus plugin legacyOsLab)
After=libvirtd.service virtqemud.service

[Service]
ExecStart=/usr/bin/python3 -I ${DAEMON}
Restart=always
RestartSec=3

[Install]
WantedBy=multi-user.target
UNIT
systemctl daemon-reload
systemctl enable legacy-os-overlayd >/dev/null 2>&1
systemctl restart legacy-os-overlayd
sleep 2
echo "active: \$(systemctl is-active legacy-os-overlayd) version: \$(${DAEMON} --version)"
"""
    }

    // ── media ──────────────────────────────────────────────────────────────

    Long osTypeId(MorpheusApi a, String code) {
        List<Map> os = (a.get('/api/options/osTypes').data ?: []) as List<Map>
        Map hit = os.find { it.code == code } ?: os.find { it.code == 'other.32' }
        hit?.id as Long ?: hit?.value as Long
    }

    static String imageTypeFor(String file) {
        String f = (file ?: '').toLowerCase()
        if (f.endsWith('.iso')) return 'iso'
        if (f.endsWith('.qcow2')) return 'qcow2'
        if (f.endsWith('.vmdk')) return 'vmdk'
        if (f.endsWith('.vhd') || f.endsWith('.vhdx')) return 'vhd'
        if (f.endsWith('.ova')) return 'ova'
        if (f.endsWith('.raw') || f.endsWith('.img') || f.endsWith('.ima') || f.endsWith('.vfd') || f.endsWith('.flp')) return 'raw'
        'iso'
    }

    private Map createImage(MorpheusApi a, String name, String imageType, String osCode, Integer minRamMB, boolean uefi = false) {
        Map vi = [name: name, imageType: imageType, osType: [id: osTypeId(a, osCode ?: 'other.32')],
                  isCloudInit: false, installAgent: false, visibility: 'private', uefi: uefi]
        String sp = (settings().storageProviderId ?: '').toString().trim()
        if (sp.isLong()) vi.storageProvider = [id: sp as Long]
        if (minRamMB) vi.minRam = minRamMB * 1048576L
        Map r = a.post('/api/virtual-images', [virtualImage: vi])
        if (!(r.virtualImage as Map)?.id) throw new IllegalStateException("could not create virtual image: ${r.msg ?: r.errors ?: r}")
        r.virtualImage as Map
    }

    /** Register media from a URL the appliance can reach (your own web server, or an official free distro). */
    Map importUrl(String name, String url, String osCode, boolean uefi = false) {
        if (!(url ==~ /(?i)https?:\/\/\S+/)) return [error: 'url must be http(s)']
        if (!(name ==~ /[A-Za-z0-9._-]{1,80}/)) return [error: 'name: letters, digits, dot, dash, underscore']
        MorpheusApi a = api()
        String file = url.tokenize('/?')[-1] ?: name
        Map vi = createImage(a, name, imageTypeFor(file), osCode, null, uefi)
        Map up = a.post("/api/virtual-images/${vi.id}/upload?url=${MorpheusApi.q(url)}&filename=${MorpheusApi.q(file)}", [:])
        [image: [id: vi.id, name: vi.name], upload: up]
    }

    static final String ADD_SHARE = 'Add your NAS share through Morpheus: Infrastructure > Clusters > (your HVM cluster) > Storage > Data Stores > Add (NFS). ' +
            'Morpheus mounts it on every host. Then enter that datastore as "Media datastore" in the Legacy OS Lab plugin settings.'

    /**
     * Where a host sees the media: the Morpheus datastore named in "Media datastore" (mounted by Morpheus on
     * every host of the cluster at its externalPath), or the older absolute host-path settings.
     * @return [root, images, source] or [error]
     */
    Map mediaRoots(Long hostId) {
        Map s = settings()
        String ds = (s.mediaDatastore ?: '').toString().trim()
        String sub = (s.imageFolder ?: '').toString().trim()
        while (sub.startsWith('/')) sub = sub.substring(1)
        while (sub.endsWith('/')) sub = sub.substring(0, sub.length() - 1)
        if (sub.contains('..')) return [error: '"Virtual images folder" must not contain ..']
        if (ds) {
            MorpheusApi a = api()
            Map srv = (a.get("/api/servers/${hostId}").server ?: [:]) as Map
            Long cid = ((srv.serverGroup ?: [:]) as Map).id as Long
            List<Map> list = cid ? ((a.get("/api/clusters/${cid}/datastores?max=200").datastores ?: []) as List<Map>) : []
            Map d = list.find { (it.id as String) == ds || it.name == ds }
            if (!d) return [error: "Media datastore '${ds}' is not on the cluster of host ${srv.name}. ".toString() + ADD_SHARE]
            if (!d.externalPath) return [error: "Media datastore '${d.name}' is not mounted yet (status ${d.status}).".toString()]
            String root = d.externalPath as String
            return [root: root, images: sub ? root + '/' + sub : null, source: "datastore ${d.name}".toString(), datastore: d.name]
        }
        String nas = (s.nasHostPath ?: '').toString().trim()
        String img = (s.imageHostPath ?: '').toString().trim()
        if (!nas && !img) return [error: 'No media source set. ' + ADD_SHARE]
        [root: nas ?: null, images: img ?: null, source: 'host path setting']
    }

    /** Which HVM hosts can see the NAS and virtual-image folders (one agent call per host). */
    Map mediaHosts() {
        List<Map> out = []
        Map first = null
        context().clusters.each { Map c ->
            c.hosts.each { Map h ->
                Map m = mediaRoots(h.id as Long)
                if (!first) first = m
                if (m.error) { out << [id: h.id, name: h.name, cluster: c.name, nas: false, images: false, error: m.error]; return }
                String nas = (m.root ?: '') as String, img = (m.images ?: '') as String
                String sc = "n=no; i=no; [ -n ${HostRunner.q(nas)} ] && [ -d ${HostRunner.q(nas ?: '/nonexistent')} ] && n=yes; [ -n ${HostRunner.q(img)} ] && [ -d ${HostRunner.q(img ?: '/nonexistent')} ] && i=yes; printf '{\"nas\":\"%s\",\"images\":\"%s\"}\\n' \"\$n\" \"\$i\""
                Map r = hosts.runJson(h.id as Long, sc, 60)
                Map j = (r.json ?: [:]) as Map
                out << [id: h.id, name: h.name, cluster: c.name, nas: j.nas == 'yes', images: j.images == 'yes', error: r.ok ? null : (r.stdErr ?: r.status)]
            }
        }
        [nasPath: first?.root, imagePath: first?.images, source: first?.source, error: first?.error, hosts: out]
    }

    /** null when the folder exists on the host, else a message naming the hosts that have it. */
    String folderMissing(Long hostId, String root, String what) {
        Map r = hosts.run(hostId, "[ -d ${HostRunner.q(root)} ] && echo present || echo missing", 60)
        if (((r.stdOut ?: '') as String).contains('present')) return null
        List<String> have = []
        try {
            String key = what == 'nas' ? 'nas' : 'images'
            have = (mediaHosts().hosts as List<Map>).findAll { it[key] }.collect { it.name as String }
        } catch (Exception ignored) {}
        String hn = hostId as String
        try { hn = ((api().get("/api/servers/${hostId}").server ?: [:]) as Map).name ?: hn } catch (Exception ignored) {}
        "${root} is not on host ${hn}. ".toString() + (have ? "Hosts that have it: ${have.join(', ')}. " : '') + ADD_SHARE
    }

    /** Files under the NAS mount path on a host. */
    Map nasList(Long hostId) {
        Map mr = mediaRoots(hostId)
        if (mr.error) return [error: mr.error]
        String root = mr.root as String
        if (!root) return [error: 'No media folder set. ' + ADD_SHARE]
        String miss = folderMissing(hostId, root, 'nas')
        if (miss) return [error: miss]
        String exts = MEDIA_EXT.collect { "-iname '*${it}'" }.join(' -o ')
        Map r = hosts.run(hostId, "cd ${HostRunner.q(root)} && find . -maxdepth 4 -type f \\( ${exts} \\) -printf '%s\\t%P\\n' | sort -k2 | head -n 2000", 120)
        if (!r.ok) return [error: r.stdErr ?: 'listing failed']
        [root: root, source: mr.source, files: ((r.stdOut ?: '') as String).readLines().findAll { it.contains('\t') }.collect {
            List<String> p = it.split('\t', 2) as List
            [path: p[1], sizeMB: ((p[0] as Long) / 1048576L).round(1)]
        }]
    }

    /**
     * Register a NAS file: a host serves just that file over HTTP for up to 30 minutes
     * (transient systemd unit), Morpheus pulls it into a virtual image, then the unit stops.
     */
    Map importNas(Long hostId, String relPath, String name, String osCode, boolean uefi = false) {
        Map mr = mediaRoots(hostId)
        if (mr.error) return [error: mr.error]
        String root = mr.root as String
        if (!root) return [error: 'No media folder set. ' + ADD_SHARE]
        if (!relPath || relPath.contains('..') || relPath.startsWith('/')) return [error: 'bad path']
        if (!(name ==~ /[A-Za-z0-9._-]{1,80}/)) return [error: 'name: letters, digits, dot, dash, underscore']
        String miss = folderMissing(hostId, root, 'nas')
        if (miss) return [error: miss]
        MorpheusApi a = api()
        Map host = (a.get("/api/servers/${hostId}").server ?: [:]) as Map
        String ip = (host.internalIp ?: host.externalIp) as String
        if (!(ip ==~ /[0-9.]+/)) return [error: 'host has no IPv4 address in Morpheus']
        String file = relPath.tokenize('/')[-1]
        String token = UUID.randomUUID().toString().replace('-', '')
        int port = 18080
        String unit = "legacy-media-${token.take(8)}"
        String dir = "/run/legacy-media-share/${token}"
        String serve = """set -e
mkdir -p ${dir}
ln -sf ${HostRunner.q(root + '/' + relPath)} ${dir}/${HostRunner.q(file)}
test -r ${dir}/${HostRunner.q(file)}
P=${port}; while ss -ltn | grep -q ":\$P "; do P=\$((P+1)); done
systemd-run --quiet --unit=${unit} -p RuntimeMaxSec=1800 python3 -I -m http.server \$P --bind ${ip} --directory /run/legacy-media-share >/dev/null
sleep 1
echo "{\\"port\\": \$P}"
"""
        Map r = hosts.runJson(hostId, serve, 60)
        if (!r.json?.port) return [error: "could not serve the file: ${r.stdErr ?: r.stdOut}".toString()]
        String url = "http://${ip}:${r.json.port}/${token}/${URLEncoder.encode(file, 'UTF-8').replace('+', '%20')}"
        Map vi
        try {
            vi = createImage(a, name, imageTypeFor(file), osCode, null, uefi)
            a.post("/api/virtual-images/${vi.id}/upload?url=${MorpheusApi.q(url)}&filename=${MorpheusApi.q(file)}", [:])
        } catch (Throwable e) {
            hosts.run(hostId, "systemctl stop ${unit} 2>/dev/null; rm -rf ${dir}", 60)
            throw e
        }
        String jobId = "nas-${vi.id}".toString()
        Map job = [id: jobId, imageId: vi.id, name: name, state: 'uploading', log: ["serving ${relPath} from host ${host.name}".toString()]]
        jobs[jobId] = job
        workers.submit({
            try {
                long until = System.currentTimeMillis() + 30 * 60_000L
                String st = null
                while (System.currentTimeMillis() < until) {
                    st = ((a.get("/api/virtual-images/${vi.id}").virtualImage ?: [:]) as Map).status as String
                    if (st == 'Active' || st?.toLowerCase()?.contains('fail') || st?.toLowerCase()?.contains('error')) break
                    sleep(5000)
                }
                job.state = st == 'Active' ? 'done' : 'failed'
                job.log << "image status ${st}".toString()
            } catch (Throwable e) {
                job.state = 'failed'; job.log << e.message
            } finally {
                hosts.run(hostId, "systemctl stop ${unit} 2>/dev/null; rm -rf ${dir}", 60)
                job.log << 'temporary file server stopped'
            }
        } as Runnable)
        [job: job]
    }

    Map job(String id) { jobs[id] ?: [error: 'no such job'] }
    Map allJobs() { [jobs: jobs.values().toList().reverse()] }
}
