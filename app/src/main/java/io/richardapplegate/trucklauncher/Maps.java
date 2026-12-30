// Copyright 2026 Richard Applegate, https://github.com/X4Applegate/truck-home
// SPDX-License-Identifier: Apache-2.0
package io.richardapplegate.trucklauncher;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;

/** The links that map apps understand for a search or for directions. */
final class Maps {
    private Maps() { }
    static final String GOOGLE = "com.google.android.apps.maps", WAZE = "com.waze";

    /** Best link first. The caller uses the first one that the chosen app says it can open. */
    static String[] links(String pkg, String place, boolean drive) {
        String q = encode(place), search = "geo:0,0?q=" + q, go = "google.navigation:q=" + q;
        if (WAZE.equals(pkg)) return new String[]{"https://waze.com/ul?q=" + q + (drive ? "&navigate=yes" : ""), search};
        return drive ? new String[]{go, search} : new String[]{search};
    }

    static String encode(String s) {
        try { return URLEncoder.encode(s, "UTF-8").replace("+", "%20"); } catch (UnsupportedEncodingException e) { return ""; }
    }
}
