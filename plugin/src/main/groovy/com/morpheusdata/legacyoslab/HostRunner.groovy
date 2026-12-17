package com.morpheusdata.legacyoslab

import groovy.json.JsonSlurper
import groovy.util.logging.Slf4j

/**
 * Runs shell on an HVM host through the Morpheus agent:
 *   POST /api/execution-request/execute?serverId=<host>  {script}
 *   GET  /api/execution-request/<uniqueId>               until it is no longer pending
 * The agent runs the script as root. Measured on 9.1.2.1 (test lab, 2026-12-12).
 * Nothing here opens SSH; Morpheus records every request.
 */
@Slf4j
class HostRunner {

    final Closure<MorpheusApi> api

    HostRunner(Closure<MorpheusApi> api) { this.api = api }

    /** @return [ok, exitCode, stdOut, stdErr, status] */
    Map run(Long hostId, String script, int timeoutSec = 120) {
        MorpheusApi a = api()
        Map r = a.post("/api/execution-request/execute?serverId=${hostId}", [script: script])
        Map er = (r.executionRequest ?: [:]) as Map
        String id = er.uniqueId as String
        if (!id) return [ok: false, status: 'error', stdErr: "no execution request id: ${r}".toString()]
        long until = System.currentTimeMillis() + timeoutSec * 1000L
        while (!(er.status in ['complete', 'failed', 'error', 'expired']) && System.currentTimeMillis() < until) {
            sleep(1500)
            er = (a.get("/api/execution-request/${id}").executionRequest ?: [:]) as Map
        }
        String code = er.exitCode?.toString()
        [ok: er.status == 'complete' && (code == null || code == '0'), status: er.status, exitCode: code,
         stdOut: er.stdOut ?: '', stdErr: er.stdErr ?: '', requestId: id]
    }

    /** Run, then parse the last JSON object line of stdout. */
    Map runJson(Long hostId, String script, int timeoutSec = 120) {
        Map r = run(hostId, script, timeoutSec)
        String line = (r.stdOut as String).readLines().reverse().find { it.trim().startsWith('{') }
        Map parsed = [:]
        if (line) { try { parsed = new JsonSlurper().parseText(line) as Map } catch (Exception ignored) {} }
        r + [json: parsed]
    }

    /** Shell-safe single-quoted literal. */
    static String q(String s) { "'" + (s ?: '').replace("'", "'\"'\"'") + "'" }

    static String b64(String s) { (s ?: '').getBytes('UTF-8').encodeBase64().toString() }
}
