package com.morpheusdata.legacyoslab

import groovy.json.JsonSlurper

/** profiles.json from the jar, with defaults merged into each profile. */
class Catalog {

    Map raw
    List<Map> profiles

    static Catalog load() {
        InputStream s = Catalog.getResourceAsStream('/legacy-os-lab/profiles.json')
        Map raw = new JsonSlurper().parse(s, 'UTF-8') as Map
        Map d = (raw.defaults ?: [:]) as Map
        List<Map> ps = ((raw.profiles ?: []) as List<Map>).collect { Map p ->
            Map out = new LinkedHashMap(p)
            out.native = ((d.native ?: [:]) as Map) + ((p.native ?: [:]) as Map)
            out.overlay = ((d.overlay ?: [:]) as Map) + ((p.overlay ?: [:]) as Map)
            out
        }
        new Catalog(raw: raw, profiles: ps)
    }

    Map get(String id) { profiles.find { it.id == id } }

    Map summary() { [profiles: profiles, unsupported: raw.unsupported ?: [], notes: raw.notes] }
}
