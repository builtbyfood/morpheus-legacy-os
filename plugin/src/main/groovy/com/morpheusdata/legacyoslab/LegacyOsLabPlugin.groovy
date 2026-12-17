package com.morpheusdata.legacyoslab

import com.morpheusdata.core.Plugin
import com.morpheusdata.model.OptionType
import com.morpheusdata.views.HandlebarsRenderer
import groovy.json.JsonSlurper
import groovy.util.logging.Slf4j

/**
 * Legacy OS Lab: run DOS, Windows 3.x-2003, OS/2, NetWare, BeOS, old BSD/Linux and friends on HVM.
 *
 *  - Catalog of hardware profiles per legacy OS (profiles.json), with what was measured.
 *  - Provision wizard: native Morpheus settings (i440fx, IDE root, rtl8139/e1000) plus a per-VM
 *    overlay (IDE CD-ROM, ne2k/pcnet, cirrus, sb16, old CPU model, no Hyper-V/HPET/ACPI ...).
 *  - The overlay is kept by legacy-os-overlayd on each host. The plugin installs and drives it
 *    only through the Morpheus agent (execution requests), never SSH.
 *  - Media: register ISO/floppy images you already have (URL or NAS path) as virtual images.
 *    The plugin never ships or downloads operating systems.
 *
 * Page: /plugin/legacyOsLab
 */
@Slf4j
class LegacyOsLabPlugin extends Plugin {

    { this.renderer = new HandlebarsRenderer() }

    static final String VERSION = '0.2.22'

    TokenSource tokens
    Catalog catalog
    HostRunner hosts
    LabService lab
    LegacyOsLabController controller

    @Override String getCode() { 'legacyOsLab' }
    @Override String getName() { 'Legacy OS Lab' }

    @Override
    void initialize() {
        setName('Legacy OS Lab')
        setDescription('Run legacy operating systems (DOS, Windows 3.x to 2003, OS/2, NetWare, BeOS, old BSD/Linux) on HVM: hardware profiles, provisioning, a host helper kept through the Morpheus agent, and media import for images you own.')
        setAuthor('Travis DeLuca')
        Closure<Map> cfg = { loadSettings() }
        tokens = new TokenSource(morpheus, cfg)
        catalog = Catalog.load()
        hosts = new HostRunner({ -> api() })
        lab = new LabService({ -> api() }, hosts, catalog, cfg)
        controller = new LegacyOsLabController(this, morpheus)
        this.controllers.add(controller)
        log.info('Legacy OS Lab initialized; page at /plugin/legacyOsLab')
    }

    @Override void onDestroy() {}

    Boolean hasCustomRenderer() { true }

    MorpheusApi api() {
        Map s = loadSettings()
        new MorpheusApi((s.applianceUrl ?: 'https://127.0.0.1') as String, { -> tokens.get() }, { -> tokens.invalidate() })
    }

    @Override
    List<OptionType> getSettings() {
        int i = 0
        [
            opt('Appliance URL', 'applianceUrl', OptionType.InputType.TEXT, 'https://127.0.0.1', i++,
                'Where the plugin calls the Morpheus API. 127.0.0.1 = this appliance.'),
            opt('API credential (Trust ID or name)', 'apiCredential', OptionType.InputType.TEXT, '', i++,
                'Infrastructure > Trust > Credentials. An API-key credential is used as the bearer token; a username/password credential ' +
                '(a dedicated admin service user) gets its own refreshed token. Numeric ID preferred.'),
            opt('API token (fallback only)', 'apiToken', OptionType.InputType.PASSWORD, null, i++,
                'Only used when no credential is set. Tokens expire.'),
            opt('Media storage provider ID (optional)', 'storageProviderId', OptionType.InputType.TEXT, '', i++,
                'Storage provider (Infrastructure > Storage > File Shares) where imported images are kept. Empty = Morpheus default.'),
            opt('Media datastore (name or ID)', 'mediaDatastore', OptionType.InputType.TEXT, '', i++,
                'A datastore on your HVM cluster that holds your ISO and floppy images, added the Morpheus way: Infrastructure > Clusters > ' +
                '(cluster) > Storage > Data Stores > Add (NFS). Morpheus mounts it on every host; Media > "From your NAS" lists it.'),
            opt('Virtual images folder (inside the media datastore, optional)', 'imageFolder', OptionType.InputType.TEXT, '', i++,
                'For floppy disks: the folder in that datastore where your media storage provider keeps virtual images as <image id>/<file>, ' +
                'for example template/iso/<appliance>/morpheus-virtual-images.'),
            opt('Advanced: NAS path on hosts (instead of a datastore)', 'nasHostPath', OptionType.InputType.TEXT, '', i++,
                'Only when not using a Media datastore: an absolute folder that exists on every host.'),
            opt('Advanced: virtual image folder on hosts (instead of a datastore)', 'imageHostPath', OptionType.InputType.TEXT, '', i++,
                'Only when not using a Media datastore.'),
        ]
    }

    private static OptionType opt(String label, String field, OptionType.InputType type, String dflt, int order, String help) {
        new OptionType(name: label, code: "legacyOsLab.${field}", fieldName: field, fieldLabel: label,
                       inputType: type, defaultValue: dflt, displayOrder: order, helpText: help)
    }

    Map loadSettings() {
        try {
            String json = morpheus.getSettings(this).blockingGet()
            if (json) return new JsonSlurper().parseText(json) as Map
        } catch (Exception e) {
            log.debug("settings unavailable, using defaults: ${e.message}")
        }
        return [:]
    }
}
