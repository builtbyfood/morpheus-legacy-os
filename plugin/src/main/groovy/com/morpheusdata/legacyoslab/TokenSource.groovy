package com.morpheusdata.legacyoslab

import com.morpheusdata.core.MorpheusContext
import groovy.json.JsonSlurper
import groovy.util.logging.Slf4j

/**
 * Supplies the bearer token the plugin uses to call the appliance's own REST API.
 *
 * "API credential" setting = a Trust credential, by numeric id (preferred) or name:
 *   - type api-key           -> its secret is used as the bearer token
 *   - type username-password -> OAuth password grant (client morph-api), refreshed automatically
 * Fallback: the pasted "API token" setting (expires).
 *
 * The secret is resolved on the appliance through the plugin API and never reaches the browser.
 */
@Slf4j
class TokenSource {

    static final String CLIENT_ID = 'morph-api'

    final MorpheusContext morpheus
    final Closure<Map> settings

    private volatile String access
    private volatile String refresh
    private volatile long expiresAt
    volatile String source
    volatile String lastError
    private volatile String failedKey
    private volatile long failedAt
    static final long FAIL_BACKOFF_MS = 10 * 60_000L

    TokenSource(MorpheusContext morpheus, Closure<Map> settings) {
        this.morpheus = morpheus
        this.settings = settings
    }

    private String base() { ((settings().applianceUrl ?: 'https://127.0.0.1') as String).replaceAll('/+$', '') }

    synchronized String get() {
        if (access && (expiresAt == 0L || System.currentTimeMillis() < expiresAt - 120_000L)) return access
        if (refresh && grant([grant_type: 'refresh_token', refresh_token: refresh], 'refresh')) return access
        String ref = (settings().apiCredential ?: '').toString().trim()
        if (ref) {
            Map c = resolve(ref)
            if (c.error) {
                lastError = "API credential: ${c.error}".toString()
            } else if (!c.username && c.secret) {
                access = c.secret as String; expiresAt = 0L; source = 'trust api-key'; lastError = null
                return access
            } else {
                String key = ref + '|' + c.username + '|' + (c.secret as String).hashCode()
                if (!(failedKey == key && System.currentTimeMillis() - failedAt < FAIL_BACKOFF_MS)) {
                    if (grant([grant_type: 'password', username: c.username as String, password: c.secret as String], 'password')) { failedKey = null; return access }
                    failedKey = key; failedAt = System.currentTimeMillis()
                }
            }
        }
        String manual = (settings().apiToken ?: '').toString().trim()
        if (manual) { source = 'setting'; return manual }
        return null
    }

    synchronized void invalidate() { access = null; expiresAt = 0 }

    /** Trust credential -> [username?, secret] or [error]. Secret values are never logged. */
    Map resolve(String ref) {
        def cred = null
        List<String> tried = []
        try {
            if (ref.isLong()) cred = morpheus.async.accountCredential.listById([ref as Long]).toList().blockingGet()?.find { true }
        } catch (Throwable e) { tried << "listById: ${e.message?.take(80)}".toString() }
        if (!cred) {
            try {
                def q = new com.morpheusdata.core.data.DataQuery().withFilter('name', ref)
                cred = morpheus.async.accountCredential.list(q).toList().blockingGet()?.find { true }
            } catch (Throwable e) { tried << "list: ${e.message?.take(80)}".toString() }
        }
        if (!cred) return [error: "credential '${ref}' not found ${tried ? '(' + tried.join('; ') + ')' : ''}".toString()]
        Map data = [:]
        try { if (cred.data instanceof Map) data.putAll(cred.data as Map) } catch (Throwable ignored) {}
        Map picked = pick(data)
        if (!picked) {
            for (String via : ['services', 'async']) {
                try {
                    def res = via == 'services' ? morpheus.services.accountCredential.loadCredentialConfig([type: cred.id], [:])
                                                : morpheus.async.accountCredential.loadCredentialConfig([type: cred.id], [:]).blockingGet()
                    if (res instanceof Map) {
                        Map r = res as Map
                        for (Object cand : [r.data, r.credential instanceof Map ? (r.credential as Map).data : null, r]) {
                            if (cand instanceof Map) { picked = pick(cand as Map); if (picked) break }
                        }
                    }
                    if (picked) break
                } catch (Throwable e) { tried << "loadCredentialConfig(${via}): ${e.message?.take(80)}".toString() }
            }
        }
        if (!picked) return [error: "credential '${ref}' has no readable secret ${tried ? '(' + tried.join('; ') + ')' : ''}".toString()]
        String type = null
        try { type = cred.type?.code } catch (Throwable ignored) {}
        return picked + [id: cred.id, name: cred.name, type: type]
    }

    private static boolean masked(Object v) { v instanceof String && (v as String) ==~ /\*{3,}/ }

    private static Map pick(Map d) {
        String user = (d.username ?: d.user) as String
        for (String k : ['password', 'apiKey', 'api_key', 'token', 'secret', 'accessKey']) {
            def v = d[k]
            if (v instanceof String && v && !masked(v)) return [username: user ?: null, secret: v]
        }
        return null
    }

    private boolean grant(Map<String, String> form, String how) {
        try {
            Map r = MorpheusApi.formPost("${base()}/oauth/token?client_id=${CLIENT_ID}&scope=write", form + [client_id: CLIENT_ID, scope: 'write'])
            if ((r.status as int) >= 400) { lastError = "${how} grant HTTP ${r.status}".toString(); if (how == 'refresh') refresh = null; return false }
            Map j = new JsonSlurper().parseText(r.body as String) as Map
            if (!j.access_token) { lastError = "${how} grant returned no access_token".toString(); return false }
            access = j.access_token as String
            refresh = (j.refresh_token ?: refresh) as String
            expiresAt = System.currentTimeMillis() + ((j.expires_in ?: 3600) as Long) * 1000L
            source = how; lastError = null
            return true
        } catch (Exception e) {
            lastError = "${how} grant: ${e.message}".toString()
            return false
        }
    }

    Map describe() {
        [source: source, hasToken: access != null, lastError: lastError,
         apiCredential: (settings().apiCredential ?: '').toString().trim() ?: null]
    }
}
