package com.morpheusdata.legacyoslab

import com.morpheusdata.core.MorpheusContext
import com.morpheusdata.core.Plugin
import com.morpheusdata.model.Permission
import com.morpheusdata.views.HTMLResponse
import com.morpheusdata.views.JsonResponse
import com.morpheusdata.views.ViewModel
import com.morpheusdata.web.PluginController
import com.morpheusdata.web.Route
import groovy.json.JsonSlurper
import groovy.util.logging.Slf4j

@Slf4j
class LegacyOsLabController implements PluginController {

    LegacyOsLabPlugin plugin
    MorpheusContext morpheus

    LegacyOsLabController(LegacyOsLabPlugin plugin, MorpheusContext morpheus) { this.plugin = plugin; this.morpheus = morpheus }

    @Override Plugin getPlugin() { plugin }
    void setPlugin(Plugin p) { this.plugin = p as LegacyOsLabPlugin }
    @Override MorpheusContext getMorpheus() { morpheus }
    Boolean isEnabled() { true }
    String getCode() { 'legacyOsLabController' }
    String getName() { 'Legacy OS Lab Controller' }

    @Override
    List<Route> getRoutes() {
        def p = { String path, String action -> Route.build(path, action, Permission.build('admin-cm', 'full')) }
        [
            p('/legacyOsLab',                  'page'),
            p('/legacyOsLab/api/catalog',      'apiCatalog'),
            p('/legacyOsLab/api/context',      'apiContext'),
            p('/legacyOsLab/api/provision',    'apiProvision'),
            p('/legacyOsLab/api/vms',          'apiVms'),
            p('/legacyOsLab/api/reapply',      'apiReapply'),
            p('/legacyOsLab/api/forget',       'apiForget'),
            p('/legacyOsLab/api/floppy',       'apiFloppy'),
            p('/legacyOsLab/api/typeText',     'apiTypeText'),
            p('/legacyOsLab/api/hosts',        'apiHosts'),
            p('/legacyOsLab/api/installHelper', 'apiInstallHelper'),
            p('/legacyOsLab/api/importUrl',    'apiImportUrl'),
            p('/legacyOsLab/api/nasList',      'apiNasList'),
            p('/legacyOsLab/api/mediaHosts',   'apiMediaHosts'),
            p('/legacyOsLab/api/importNas',    'apiImportNas'),
            p('/legacyOsLab/api/jobs',         'apiJobs'),
            p('/legacyOsLab/api/diag',         'apiDiag'),
            p('/legacyOsLab/api/setup',        'apiSetup'),
            p('/legacyOsLab/api/createPlan',   'apiCreatePlan'),
        ]
    }

    def page(ViewModel<Map> model) { HTMLResponse.success(Page.html(safeNonce(model))) }

    def apiCatalog(ViewModel<Map> model) {
        safe {
            // Prove the credential works (the token source only knows its state after a call).
            Map api = [:]
            try { Map w = plugin.api().get('/api/whoami'); api.user = (w.user as Map)?.username; if (!api.user) api.error = (w.msg ?: 'whoami returned no user') }
            catch (Exception e) { api.error = e.message }
            plugin.catalog.summary() + [version: LegacyOsLabPlugin.VERSION, helper: LabService.bundledDaemonVersion(), token: plugin.tokens.describe(), api: api]
        }
    }

    def apiContext(ViewModel<Map> model) { safe { plugin.lab.context() } }

    /** Query params (the page calls every route with GET, as Migration Assist does): profile, name, clusterId, hostId, networkId, imageId, planId, memoryMB, diskGB, nicType */
    def apiProvision(ViewModel<Map> model) {
        safe {
            Map b = body(model)
            ['clusterId', 'hostId', 'networkId', 'imageId', 'planId', 'memoryMB', 'diskGB', 'siteId'].each { k ->
                def v = b[k]; b[k] = (v != null && v.toString().isLong()) ? (v.toString() as Long) : null
            }
            plugin.lab.provision(b)
        }
    }

    def apiVms(ViewModel<Map> model) { safe { plugin.lab.vms() } }

    def apiReapply(ViewModel<Map> model) { safe { plugin.lab.reapply(longParam(model, 'instanceId')) } }

    def apiForget(ViewModel<Map> model) { safe { plugin.lab.forget(longParam(model, 'instanceId')) } }

    /** ?instanceId=&imageId=(empty = eject)&boot=true|false */
    def apiFloppy(ViewModel<Map> model) {
        safe {
            String img = param(model, 'imageId')
            plugin.lab.setFloppy(longParam(model, 'instanceId'), img?.isLong() ? (img as Long) : null, param(model, 'boot') == 'true')
        }
    }

    /** ?instanceId=&text=&enter=true|false : types the text into the VM's keyboard. */
    def apiTypeText(ViewModel<Map> model) {
        safe { plugin.lab.typeText(longParam(model, 'instanceId'), param(model, 'text'), param(model, 'enter') == 'true') }
    }

    def apiHosts(ViewModel<Map> model) { safe { plugin.lab.hostStatus() } }

    def apiSetup(ViewModel<Map> model) { safe { plugin.lab.setupStatus() } }

    def apiCreatePlan(ViewModel<Map> model) { safe { plugin.lab.createLabPlan() } }

    def apiInstallHelper(ViewModel<Map> model) {
        safe {
            String h = param(model, 'hostId')
            plugin.lab.installHelper(h?.isLong() ? (h as Long) : null)
        }
    }

    def apiImportUrl(ViewModel<Map> model) {
        safe {
            Map b = body(model)
            plugin.lab.importUrl(b.name as String, b.url as String, b.osType as String, b.uefi == true)
        }
    }

    def apiMediaHosts(ViewModel<Map> model) { safe { plugin.lab.mediaHosts() } }

    def apiNasList(ViewModel<Map> model) { safe { plugin.lab.nasList(longParam(model, 'hostId')) } }

    def apiImportNas(ViewModel<Map> model) {
        safe {
            Map b = body(model)
            plugin.lab.importNas(b.hostId.toString() as Long, b.path as String, b.name as String, b.osType as String, b.uefi == true)
        }
    }

    def apiJobs(ViewModel<Map> model) {
        safe { String id = param(model, 'id'); id ? plugin.lab.job(id) : plugin.lab.allJobs() }
    }

    def apiDiag(ViewModel<Map> model) {
        safe {
            Map out = [token: plugin.tokens.describe(), version: LegacyOsLabPlugin.VERSION, helper: LabService.bundledDaemonVersion()]
            try { Map w = plugin.api().get('/api/whoami'); out.whoami = [(w.user as Map)?.username, (w.appliance as Map)?.buildVersion] } catch (Exception e) { out.whoamiError = e.message }
            out
        }
    }

    // ── helpers ─────────────────────────────────────────────────────────────

    private static def safe(Closure<Map> c) {
        try { return JsonResponse.of(c() ?: [:]) }
        catch (Throwable e) {
            log.warn("legacy-os-lab: ${e.class.simpleName}: ${e.message}")
            return JsonResponse.of([error: "${e.class.simpleName}: ${e.message}".toString()])
        }
    }

    private static boolean isPost(ViewModel<Map> model) {
        try { return (model?.request?.method ?: '').equalsIgnoreCase('POST') } catch (Exception ignored) { return false }
    }

    /** JSON body if there is one, else the request parameters. */
    private static Map body(ViewModel<Map> model) {
        Map out = [:]
        try {
            def req = model?.request
            String ct = req?.contentType ?: ''
            if (ct.contains('json')) {
                String txt = req.reader.text
                if (txt) out.putAll(new JsonSlurper().parseText(txt) as Map)
            }
        } catch (Exception e) { log.debug("body: ${e.message}") }
        if (!out) {
            try { model?.request?.parameterMap?.each { k, v -> out[k] = (v instanceof String[] && v.length) ? v[0] : v } } catch (Exception ignored) {}
            try { (model?.object ?: [:]).each { k, v -> if (!out.containsKey(k)) out[k] = v } } catch (Exception ignored) {}
        }
        out
    }

    private static Long longParam(ViewModel<Map> model, String key) {
        String v = param(model, key)
        if (!v?.isLong()) throw new IllegalArgumentException("${key} is required")
        v as Long
    }

    private static String param(ViewModel<Map> model, String key) {
        def v = null
        try { v = model?.object?.get(key) } catch (Exception ignored) {}
        if (v == null) v = model?.request?.getParameter(key)
        return v?.toString()
    }

    private static String safeNonce(ViewModel model) {
        try { return (model?.request?.getAttribute('js-nonce') ?: '') as String } catch (Exception ignored) { return '' }
    }
}
