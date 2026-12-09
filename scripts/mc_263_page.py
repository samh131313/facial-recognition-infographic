"""Minecraft 26.3 tab: the official Eaglercraft 26.3 client, wrapped in the same page as the 1.12.2 and 1.9.4 tabs.

  python /tmp/mc_263_page.py /tmp/eaglercraft-26.3-d1f498e8-660812af.zip [/data/mysite]
  then: docker restart liquidity_web            (no Appliku deploy needed)

What it sets up
* /minecraft-26.3 = the 1.12.2 page (/minecraft-1.12) rebuilt for 26.3 at run time: same header, launcher buttons
  (Launch, Open in new tab, Open in about:blank / Cloak, Expand, Fullscreen), Liquidity SMP help, guides.
  The launcher is the 1.12 launcher.js with the game URL changed to /minecraft/263/ and Fullbright left out
  (26.3 resets brightness above 100 %). The resource-pack card says "26.3 packs coming soon": the Liquidity packs
  are 1.9/1.12 format and do not work on 26.3 yet.
* /minecraft/263/ = the game itself. Only the official CDN zip is accepted:
  https://cdn.eaglercraft.net/objects/dl/26.3/eaglercraft-26.3-d1f498e8-660812af.zip
  (zip sha256 660812af..., exactly one file eaglercraft-26.3-d1f498e8.html, 78,104,158 bytes, html sha256 9384a809...).
  Anything else: nothing changes.
* Changes to the game file (exact-text anchors in the official HTML; the official file stays the source):
  1. Launch options: separate storage (worlds_263, resourcePacks_263, localStorage namespace _eaglercraft263), so
     26.3 never touches the 1.12/1.9 saves; Liquidity SMP and the site relay in the client's own option block.
  2. A small start-up script that runs before the game boots, every time:
     - relays: the 26.3 client ignores the relays option and keeps its own list (localStorage relay.list.v3 /
       relay.uri, default wss://relay.eaglercraft.net). The script sets that list to the site relay
       (wss://<site>/eagler-relay) only.
     - server list (servers.dat in the game's own IndexedDB filesystem): removes the client's defaults
       (ArchMC, Hypixel), puts "Liquidity SMP" (wss://<site>/mc) first, keeps the player's own servers.
  3. The client re-inserts ArchMC and Hypixel at the top of the list on every start (they are hard-coded "pinned"
     servers; there is no option for it and a stored list cannot remove them). The start-up script therefore patches
     the decoded game code in memory, before it is compiled: in the function that inserts the two pinned servers,
     the two `call 1139` (List.add(int, Object)) instructions become `drop drop drop` (same 3 bytes, same stack
     effect). It only patches when each 31-byte pattern below is found exactly once; otherwise the game runs
     unpatched (the CSP still blocks those servers). The game file itself and its payload are not changed.
     Official classes.wasm sha256 ab8df684... -> patched d7d67b27... (PATCH_WASM_SHA / PATCHED_WASM_SHA).
* The game route sends a Content-Security-Policy that only allows this site (connect-src 'self' + wss://<site>/
  eagler-relay + wss://<site>/mc). That blocks the client's analytics, outside servers and outside relays.
* Chat sidebar "Minecraft 26.3" row and the in-chat app list point at /minecraft-26.3.
Safe to re-run. Backup (first run that changes the app): flask_app.py.bak-mc263-tab
Requires mc_112_page.py (the /minecraft-1.12 page is the template).
"""
import ast
import gzip
import hashlib
import io
import os
import py_compile
import re
import shutil
import sys
import zipfile

ARGS = [a for a in sys.argv[1:] if not a.startswith('--')]
SRC = ARGS[0] if len(ARGS) > 0 else '/tmp/eaglercraft-26.3-d1f498e8-660812af.zip'
SITE = ARGS[1] if len(ARGS) > 1 else '/data/mysite'

ZIP_SHA = '660812afe064de1da9d535652ec267c9291317a89e78b43b57554965088a7fda'
HTML_NAME = 'eaglercraft-26.3-d1f498e8.html'
HTML_SIZE = 78104158
HTML_SHA = '9384a8093cbd67ad17c04d21af52d784ed31063b391c3e576ad93611f1e51276'

# The in-memory code patch (documented above). Checked offline against the official classes.wasm
# (decoded eag-inline-wasm-br payload, 112,018,394 bytes): each OLD pattern occurs exactly once.
PATCH_WASM_SHA = 'ab8df684b7baf05a8cc5dbf9ed8b7619391de9c2e06579fd41a4b429f116c8c9'    # official, 112,018,394 bytes
PATCHED_WASM_SHA = 'd7d67b27884d912b87a3a1edea3538d0f2e0800856a9456f0893815aae40a5ba'  # after the two patches
WASM_PATCHES = [
    # Hypixel: i32.const 5; local.set 4; call 1139 -> drop x3
    ('410020010c010bd0e6b0014100d00b0b4105210410f3082005106b04400c0f',
     '410020010c010bd0e6b0014100d00b0b410521041a1a1a2005106b04400c0f'),
    # ArchMC: i32.const 10; local.set 4; call 1139 -> drop x3
    ('410020020c010bd0e6b0014100d00b0b410a210410f3082005106b04400c01',
     '410020020c010bd0e6b0014100d00b0b410a21041a1a1a2005106b04400c01'),
]

OPTS_ANCHOR = '\t\t\tworldsDB: "worlds",\n\t\t\tresourcePacksDB: "resourcePacks",\n'
OPTS = ('\t\t\tworldsDB: "worlds_263",\n'
        '\t\t\tresourcePacksDB: "resourcePacks_263",\n'
        '\t\t\tlocalStorageNamespace: "_eaglercraft263",\n'
        '\t\t\tservers: [{ addr: new URL("/mc", document.baseURI).href.replace(/^http/, "ws"), '
        'name: "Liquidity SMP", hideAddr: false }],\n'
        '\t\t\trelays: [{ addr: new URL("/eagler-relay", document.baseURI).href.replace(/^http/, "ws"), '
        'comment: "Liquidity", primary: true }],\n'
        '\t\t\tcheckRelaysForUpdates: false,\n'
        '\t\t\tallowServerRedirects: false,\n')
WASM_ANCHOR = 'cachedWasm = decodeWorkerWasm("eag-inline-wasm-br", clean);'
WASM_HOOK = ('cachedWasm = decodeWorkerWasm("eag-inline-wasm-br", clean).then(function (raw) '
             '{ return window.__lq263PatchWasm ? window.__lq263PatchWasm(raw) : raw; });')
BOOT_ANCHOR = '\t\t\t\twindow.__eagPrepareInlineAssets();\n'
BOOT_WAIT = '\t\t\t\tawait window.__lq263Ready;\n'
MODULE_ANCHOR = '<script type="module">'


def _tabs(js, base=4):
    """JS written with 2-space indents -> the official file's tab indents (base tabs + one per 2 spaces)."""
    out = []
    for line in js.strip('\n').split('\n'):
        n = len(line) - len(line.lstrip(' '))
        out.append(('\t' * (base + n // 2) + line.lstrip(' ')) if line.strip() else '')
    return '\n'.join(out) + '\n\n'


# 4. Device profile (C10). Upstream steps a desktop down to "desktop-low" (1 mesh worker, pixel ratio 1) after a
#    session that died while starting, and keeps that until the game BUILD changes - i.e. for ever on this site.
#    Here: (a) the launcher's per-browser "Performance profile" (Auto / Desktop / Desktop-low; localStorage
#    liquidity263.perfProfile) works like ?device= (?device= still wins; phones and tablets always use Auto);
#    (b) on a strong desktop (8+ threads, 8+ GB or unknown) a step-down lasts at most 24 hours and ends after one
#    good start (2 minutes running, visible); after 3 step-downs within 7 days it is kept for 7 days instead.
#    Weaker computers keep the upstream behaviour.
PROFILE_ANCHOR = (
    '\t\t\t\tvar forcedMatch = /[?&]device=([a-z-]+)/.exec(location.search || "");\n'
    '\t\t\t\tvar forced = !!(forcedMatch && PROFILES.hasOwnProperty(forcedMatch[1]));\n'
    '\t\t\t\tif (forced) {\n\t\t\t\t\tid = forcedMatch[1];\n\t\t\t\t\treasons = ["forced by ?device=" + id];\n\t\t\t\t}\n\n'
    '\t\t\t\tvar journal = window.__eaglerCrashJournal;\n'
    '\t\t\t\tvar build = journal ? journal.build : "";\n'
    '\t\t\t\tvar previous = journal ? journal.previousSession : null;\n'
    '\t\t\t\tvar learned = readLearned();\n'
    '\t\t\t\t// A new build may fit where the old one did not, so start over with each build.\n'
    '\t\t\t\tif (learned && learned.build !== build) {\n\t\t\t\t\tlearned = null;\n\t\t\t\t\twriteLearned(null);\n\t\t\t\t}\n'
    '\t\t\t\tif (!forced && STEP_DOWN[id] && previous && previous.build === build && previous.device\n'
    '\t\t\t\t\t\t&& previous.device.id === id && !previous.device.forced && endedByOS(previous, PROFILES[id].mobile)) {\n'
    '\t\t\t\t\tlearned = { build: build, from: id, to: STEP_DOWN[id], at: Date.now(), stage: String(previous.stage || "") };\n'
    '\t\t\t\t\twriteLearned(learned);\n\t\t\t\t}\n'
    '\t\t\t\tif (!forced && learned && learned.from === id && PROFILES.hasOwnProperty(learned.to)) {\n'
    '\t\t\t\t\treasons.push("stepped down from " + id + " after a session ended at " + (learned.stage || "an unknown stage"));\n'
    '\t\t\t\t\tid = learned.to;\n\t\t\t\t}\n\n')
PROFILE = _tabs(r'''
// Liquidity (mc_263_page.py): the launcher's Performance profile, and a start-up crash step-down that does not
// stick on a strong desktop (upstream keeps it until the game build changes).
var LQ_PREF_KEY = "liquidity263.perfProfile", LQ_STRIKES_KEY = "liquidity263.stepDowns", LQ_DAY = 86400000;
function lqLog(m) { try { if (window.__log) window.__log.push("L:[liquidity] " + m); } catch (e) {} }
var lqPref = "auto";
try { lqPref = String(localStorage.getItem(LQ_PREF_KEY) || "auto"); } catch (e) {}
var lqStrong = !mobile && (Number(nav.hardwareConcurrency) || 0) >= 8 && (memoryGb === 0 || memoryGb >= 8);
var lqStrikes = [];
try { lqStrikes = JSON.parse(localStorage.getItem(LQ_STRIKES_KEY) || "[]"); } catch (e) {}
if (!Array.isArray(lqStrikes)) lqStrikes = [];
lqStrikes = lqStrikes.filter(function (t) { var a = Date.now() - Number(t); return a >= 0 && a < 7 * LQ_DAY; });
var lqStepped = false;
var forcedMatch = /[?&]device=([a-z-]+)/.exec(location.search || "");
var forced = !!(forcedMatch && PROFILES.hasOwnProperty(forcedMatch[1]));
if (forced) {
  id = forcedMatch[1];
  reasons = ["forced by ?device=" + id];
} else if (!mobile && (lqPref === "desktop" || lqPref === "desktop-low")) {
  id = lqPref;
  forced = true;
  reasons = ["chosen on the launcher (Performance profile: " + lqPref + ")"];
}

var journal = window.__eaglerCrashJournal;
var build = journal ? journal.build : "";
var previous = journal ? journal.previousSession : null;
var learned = readLearned();
// A new build may fit where the old one did not, so start over with each build.
if (learned && learned.build !== build) {
  learned = null;
  writeLearned(null);
}
if (!forced && STEP_DOWN[id] && previous && previous.build === build && previous.device
    && previous.device.id === id && !previous.device.forced && endedByOS(previous, PROFILES[id].mobile)) {
  learned = { build: build, from: id, to: STEP_DOWN[id], at: Date.now(), stage: String(previous.stage || "") };
  writeLearned(learned);
  lqStrikes.push(Date.now());
  try { localStorage.setItem(LQ_STRIKES_KEY, JSON.stringify(lqStrikes)); } catch (e) {}
}
var lqHold = lqStrikes.length >= 3;
if (!forced && learned && lqStrong) {
  var lqAge = Date.now() - (Number(learned.at) || 0);
  if (!(lqAge >= 0 && lqAge < (lqHold ? 7 : 1) * LQ_DAY)) {
    learned = null;
    writeLearned(null);
    reasons.push("old start-up step-down expired");
  }
}
if (!forced && learned && learned.from === id && PROFILES.hasOwnProperty(learned.to)) {
  reasons.push("stepped down from " + id + " after a session ended at " + (learned.stage || "an unknown stage"));
  id = learned.to;
  lqStepped = true;
}
// One good start (2 minutes running, visible) on the stepped-down profile ends the step-down on a strong desktop.
if (lqStepped && lqStrong && !lqHold && journal && typeof journal.snapshot === "function") {
  var lqAt = learned.at;
  var lqTimer = setInterval(function () {
    var s = null;
    try { s = journal.snapshot(); } catch (e) {}
    if (!s || s.state === "fatal" || s.state === "navigation") { clearInterval(lqTimer); return; }
    if (s.state === "running" && !document.hidden && Date.now() - s.startedAt >= 120000) {
      clearInterval(lqTimer);
      var cur = readLearned();
      if (cur && cur.at === lqAt) {
        writeLearned(null);
        lqLog("good start on " + cur.to + ": the next start uses " + cur.from + " again");
      }
    }
  }, 10000);
}
''')

PRESTART = r'''<script>
/* Liquidity (mc_263_page.py): site relay only, Liquidity SMP first in the server list, no pinned outside servers. */
(function () {
  "use strict";
  var NS = "_eaglercraft263.", WS = location.origin.replace(/^http/, "ws");
  var RELAY = WS + "/eagler-relay", MC = WS + "/mc", NAME = "Liquidity SMP";
  var DB = "_net_lax1dude_eaglercraft_v1_8_internal_PlatformFilesystem_1_8_8_worlds_263";
  var DROP_IP = { "wss://arch.mc": 1, "hypixel.net": 1 }, DROP_NAME = { "ArchMC (Cracked)": 1, "Hypixel (Online)": 1 };
  var PATCHES = __PATCHES__;
  function log(m) { try { if (window.__log) window.__log.push("L:[liquidity] " + m); } catch (e) {} }

  try {
    if (localStorage.getItem(NS + "relay.beforeLiquidity263") === null) {
      localStorage.setItem(NS + "relay.beforeLiquidity263", JSON.stringify({
        list: localStorage.getItem(NS + "relay.list.v3"), uri: localStorage.getItem(NS + "relay.uri") }));
    }
    localStorage.setItem(NS + "relay.list.v3", btoa(JSON.stringify([{ detected: "singleplayer", "private": false,
      address: RELAY, capability: "auto", name: "Liquidity" }])));
    localStorage.setItem(NS + "relay.uri", btoa(RELAY));
  } catch (e) { log("relay setup failed: " + e); }

  // --- minimal NBT (uncompressed servers.dat) ---
  function readNBT(buf) {
    var u = new Uint8Array(buf), dv = new DataView(buf), p = 0, td = new TextDecoder();
    function str() { var n = dv.getUint16(p); p += 2; var s = td.decode(u.subarray(p, p + n)); p += n; return s; }
    function raw(n) { var r = u.slice(p, p + n); p += n; return r; }
    function val(t) {
      switch (t) {
        case 1: return raw(1); case 2: return raw(2); case 3: return raw(4); case 4: return raw(8);
        case 5: return raw(4); case 6: return raw(8);
        case 7: { var n = dv.getInt32(p); p += 4; return raw(n); }
        case 8: return str();
        case 9: { var et = u[p++], c = dv.getInt32(p), a = []; p += 4; for (var i = 0; i < c; i++) a.push(val(et)); return { et: et, items: a }; }
        case 10: { var o = []; for (;;) { var tt = u[p++]; if (tt === 0) return o; var nm = str(); o.push({ n: nm, t: tt, v: val(tt) }); } }
        case 11: { var n2 = dv.getInt32(p); p += 4; return raw(n2 * 4); }
        case 12: { var n3 = dv.getInt32(p); p += 4; return raw(n3 * 8); }
      }
      throw new Error("bad NBT tag " + t);
    }
    if (u[p++] !== 10) throw new Error("not an NBT compound");
    var name = str();
    var root = val(10);
    if (p !== u.length) throw new Error("trailing bytes");
    return { name: name, root: root };
  }
  function writeNBT(doc) {
    var out = [], te = new TextEncoder();
    function b(x) { out.push(Uint8Array.of(x)); }
    function i32(n) { out.push(Uint8Array.of(n >>> 24, (n >>> 16) & 255, (n >>> 8) & 255, n & 255)); }
    function str(s) { var e = te.encode(s); out.push(Uint8Array.of(e.length >> 8, e.length & 255), e); }
    function val(t, v) {
      if (t >= 1 && t <= 6) out.push(v);
      else if (t === 7) { i32(v.length); out.push(v); }
      else if (t === 8) str(v);
      else if (t === 9) { b(v.et); i32(v.items.length); v.items.forEach(function (x) { val(v.et, x); }); }
      else if (t === 10) { v.forEach(function (e) { b(e.t); str(e.n); val(e.t, e.v); }); b(0); }
      else if (t === 11) { i32(v.length / 4); out.push(v); }
      else if (t === 12) { i32(v.length / 8); out.push(v); }
    }
    b(10); str(doc.name); val(10, doc.root);
    var len = 0; out.forEach(function (x) { len += x.length; });
    var r = new Uint8Array(len), o = 0; out.forEach(function (x) { r.set(x, o); o += x.length; });
    return r;
  }
  function field(c, n) { for (var i = 0; i < c.length; i++) if (c[i].n === n) return c[i]; return null; }
  function sameIp(a) { return String(a || "").trim().replace(/\/+$/, "").toLowerCase() === MC.toLowerCase(); }

  function seedServers() {
    if (!window.indexedDB) return Promise.resolve();
    return new Promise(function (resolve) {
      var req = indexedDB.open(DB, 1);
      req.onupgradeneeded = function (ev) {
        // First visit: create the game's filesystem store exactly as the game does (v1, store "filesystem", keyPath ["path"]).
        if (ev.oldVersion === 0) req.result.createObjectStore("filesystem", { keyPath: ["path"] });
      };
      req.onerror = req.onblocked = function () { log("server list: database not available"); resolve(); };
      req.onsuccess = function () {
        var db = req.result;
        if (!db.objectStoreNames.contains("filesystem")) { db.close(); resolve(); return; }
        var tx = db.transaction("filesystem", "readwrite"), st = tx.objectStore("filesystem");
        var g = st.get(["servers.dat"]);
        g.onsuccess = function () {
          try {
            var rec = g.result, doc, list;
            if (rec && rec.data) {
              doc = readNBT(rec.data instanceof ArrayBuffer ? rec.data : new Uint8Array(rec.data).slice().buffer);
              var f = field(doc.root, "servers");
              if (!f) { f = { n: "servers", t: 9, v: { et: 10, items: [] } }; doc.root.push(f); }
              if (f.t !== 9 || (f.v.et !== 10 && f.v.items.length)) { log("server list: unexpected format, left alone"); return; }
              f.v.et = 10; list = f.v.items;
            } else {
              list = []; doc = { name: "", root: [{ n: "servers", t: 9, v: { et: 10, items: list } }] };
            }
            var before = JSON.stringify(list.map(function (c) { var i = field(c, "ip"), n = field(c, "name"), h = field(c, "hidden");
              var mode = field(c, "connectionMode");
              return [i && i.v, n && n.v, h && h.v && h.v[0], mode && mode.v]; }));
            var kept = [], ours = null;
            list.forEach(function (c) {
              var ip = field(c, "ip"), nm = field(c, "name");
              var ipv = ip && typeof ip.v === "string" ? ip.v.trim().toLowerCase() : "";
              if (DROP_IP[ipv.replace(/\/+$/, "")]) return;
              if (ip && sameIp(ip.v)) { if (!ours) ours = c; return; }
              kept.push(c);
            });
            if (!ours) {
              ours = [{ n: "connectionMode", t: 8, v: "eaglerx" }, { n: "ip", t: 8, v: MC },
                      { n: "hidden", t: 1, v: Uint8Array.of(0) }, { n: "name", t: 8, v: NAME }];
            } else {
              var h = field(ours, "hidden"); if (h && h.t === 1) h.v = Uint8Array.of(0);
              if (!h) ours.push({ n: "hidden", t: 1, v: Uint8Array.of(0) });
              var nameField = field(ours, "name");
              if (nameField) { nameField.t = 8; nameField.v = NAME; }
              else ours.push({ n: "name", t: 8, v: NAME });
              var mode = field(ours, "connectionMode");
              if (mode) { mode.t = 8; mode.v = "eaglerx"; }
              else ours.push({ n: "connectionMode", t: 8, v: "eaglerx" });
            }
            kept.unshift(ours);
            list.length = 0; Array.prototype.push.apply(list, kept);
            var after = JSON.stringify(list.map(function (c) { var i = field(c, "ip"), n = field(c, "name"), h = field(c, "hidden");
              var mode = field(c, "connectionMode");
              return [i && i.v, n && n.v, h && h.v && h.v[0], mode && mode.v]; }));
            if (after !== before || !rec) {
              var updated = Object.assign({}, rec || {}, { path: "servers.dat", data: writeNBT(doc).buffer });
              if (rec) {
                var backup = st.get(["servers.dat.liquidity-before263"]);
                backup.onsuccess = function () {
                  if (!backup.result) st.put(Object.assign({}, rec, { path: "servers.dat.liquidity-before263" }));
                  st.put(updated);
                };
              } else st.put(updated);
              log("server list: Liquidity SMP first, outside defaults removed");
            }
          } catch (e) { log("server list left alone: " + e); }
        };
        tx.oncomplete = tx.onabort = tx.onerror = function () { db.close(); resolve(); };
      };
    });
  }
  // --- first launch: the player's name, never a random one (never overwrites an existing 26.3 name) ---
  function validName(n) { return typeof n === "string" && /^[A-Za-z0-9_]{3,16}$/.test(n); }
  function b64Name(k) {
    try { var v = localStorage.getItem(k); if (!v) return null; var n = decodeURIComponent(escape(atob(v))); return validName(n) ? n : null; }
    catch (e) { return null; }
  }
  function name112() {
    try {
      var v = localStorage.getItem("_eaglercraft112.p");
      if (!v || typeof DecompressionStream !== "function") return Promise.resolve(null);
      var b = Uint8Array.from(atob(v), function (c) { return c.charCodeAt(0); });
      return new Response(new Blob([b]).stream().pipeThrough(new DecompressionStream("gzip"))).arrayBuffer()
        .then(function (raw) { var f = field(readNBT(raw).root, "username"); return f && f.t === 8 && validName(f.v) ? f.v : null; })
        .catch(function () { return null; });
    } catch (e) { return Promise.resolve(null); }
  }
  function askName() {
    return new Promise(function (done) {
      function show() {
        var box = document.createElement("div");
        box.setAttribute("style", "position:fixed;inset:0;z-index:2147483647;background:#111;color:#eee;display:flex;align-items:center;justify-content:center;font:16px/1.5 system-ui,sans-serif");
        box.innerHTML = '<form style="max-width:360px;padding:24px;background:#1d1f24;border:1px solid #333;border-radius:12px">' +
          '<h2 style="margin:0 0 8px;font-size:20px">Choose your username</h2>' +
          '<p style="margin:0 0 12px;color:#aaa">Already play on Liquidity SMP? Use the same name, capitals included: your items, homes and password belong to it.</p>' +
          '<input name="n" maxlength="16" autocomplete="off" spellcheck="false" style="width:100%;box-sizing:border-box;padding:8px;font-size:16px;border-radius:6px;border:1px solid #555;background:#000;color:#fff">' +
          '<p class="e" style="min-height:1.5em;margin:6px 0;color:#f88;font-size:14px"></p>' +
          '<button style="padding:8px 16px;font-size:16px;border-radius:6px">Start</button></form>';
        document.body.appendChild(box);
        var f = box.querySelector("form"), inp = f.n, err = box.querySelector(".e");
        inp.focus();
        inp.oninput = function () { err.textContent = ""; };
        f.onsubmit = function (ev) {
          ev.preventDefault();
          var n = inp.value.trim();
          if (!validName(n)) { err.textContent = "3 to 16 letters, numbers or _"; return; }
          box.remove(); done(n);
        };
      }
      if (document.body) show(); else document.addEventListener("DOMContentLoaded", show);
    });
  }
  function i32b(n) { return Uint8Array.of(n >>> 24, (n >>> 16) & 255, (n >>> 8) & 255, n & 255); }
  function writeProfile(n) {
    // Same record the game writes on "Done" (_eaglercraft263.p, uncompressed NBT, base64); default skin.
    var doc = { name: "", root: [
      { n: "capes", t: 9, v: { et: 0, items: [] } }, { n: "presetCape", t: 3, v: i32b(0) }, { n: "customCape", t: 3, v: i32b(-1) },
      { n: "skins", t: 9, v: { et: 0, items: [] } }, { n: "username", t: 8, v: n },
      { n: "hideDefaultUsernameWarning26", t: 1, v: Uint8Array.of(1) },
      { n: "presetSkin", t: 3, v: i32b(0) }, { n: "customSkin", t: 3, v: i32b(-1) }] };
    var b = writeNBT(doc), s = "";
    for (var i = 0; i < b.length; i++) s += String.fromCharCode(b[i]);
    localStorage.setItem(NS + "p", btoa(s));
    localStorage.setItem(NS + "username", btoa(n));
  }
  function nameStep() {
    // Only on a true first launch: no 26.3 profile at all. An existing profile is never changed.
    try { if (localStorage.getItem(NS + "p")) return Promise.resolve(); } catch (e) { return Promise.resolve(); }
    return name112().then(function (n) { return n || b64Name("_eaglercraftX.username"); })
      .then(function (n) { return n ? (log("username taken from this browser's 1.12/1.9 profile"), n) : askName(); })
      .then(function (n) {
        try { if (!localStorage.getItem(NS + "p")) writeProfile(n); } catch (e) { log("profile: " + e); }
      });
  }

  // Fullscreen belongs to the top document even when the game is in a same-origin iframe.
  // Only Esc is captured, only while this game owns DOM fullscreen. Chromium retains long-Esc exit.
  (function () {
    var host = window, outerFrame = null;
    try {
      while (host.parent !== host) {
        var parent = host.parent; void parent.document;
        outerFrame = host.frameElement; host = parent;
      }
    } catch (e) { return; }
    var doc = host.document, keyboard = host.navigator.keyboard;
    if (!keyboard || typeof keyboard.lock !== "function") return;
    var pending = false, locked = false, gone = false, failures = 0;
    function ownsFullscreen() {
      var full = doc.fullscreenElement;
      return !!full && (host === window || full === outerFrame || (outerFrame && full.contains(outerFrame)));
    }
    function unlock() {
      if (locked) { try { keyboard.unlock(); } catch (e) {} }
      locked = false;
    }
    function captureEscape() {
      if (gone || pending || locked || !ownsFullscreen()) return;
      pending = true;
      Promise.resolve().then(function () { return keyboard.lock(["Escape"]); }).then(function () {
        pending = false; locked = true;
        if (gone || !ownsFullscreen()) unlock();
        else log("fullscreen Esc captured");
      }, function (e) {
        pending = false;
        if (++failures <= 3) log("fullscreen Esc capture unavailable: " + (e && e.name || "error"));
      });
    }
    function changed() { if (ownsFullscreen()) captureEscape(); else unlock(); }
    function trustedInput(e) { if (e.isTrusted) captureEscape(); }
    function cleanup() {
      gone = true; unlock();
      doc.removeEventListener("fullscreenchange", changed);
      doc.removeEventListener("pointerdown", trustedInput, true);
      if (doc !== document) document.removeEventListener("pointerdown", trustedInput, true);
    }
    doc.addEventListener("fullscreenchange", changed);
    doc.addEventListener("pointerdown", trustedInput, true);
    if (doc !== document) document.addEventListener("pointerdown", trustedInput, true);
    window.addEventListener("pagehide", cleanup, { once: true });
    changed();
  })();

  // --- C3 camera flicks: with pointer lock, Chrome sometimes reports one mousemove with a huge bogus movementX/Y
  // (jumps out of near-standstill, or right after the lock starts). Zero only such single spikes before the game
  // reads them; every normal event passes through unchanged, so sensitivity stays the same. ---
  (function () {
    var SPIKE = 250, CALM = 40, lastT = 0, lastM = 0, lockT = 0, dropped = 0;
    document.addEventListener("pointerlockchange", function () { lockT = performance.now(); lastT = 0; lastM = 0; }, true);
    window.addEventListener("mousemove", function (e) {
      if (!document.pointerLockElement) return;
      var dx = e.movementX || 0, dy = e.movementY || 0, m = Math.max(Math.abs(dx), Math.abs(dy)), t = e.timeStamp || performance.now();
      var fromRest = !lastT || t - lastT > 60 || lastM <= CALM, justLocked = t - lockT < 120;
      lastT = t;
      if ((m >= SPIKE && fromRest) || (justLocked && m >= 120)) {
        try {
          Object.defineProperty(e, "movementX", { value: 0, configurable: true });
          Object.defineProperty(e, "movementY", { value: 0, configurable: true });
        } catch (x) { return; }
        if (++dropped <= 20) log("mouse spike ignored: " + dx + "," + dy);
        return;
      }
      lastM = m;
    }, true);
  })();

  // --- tutorial off for everyone: only the "tutorialStep" line of the game's saved settings (_eaglercraft263.g = base64(gzip(options text))) ---
  function gzText(text) {
    var r = new Response(new Blob([new TextEncoder().encode(text)]).stream().pipeThrough(new CompressionStream("gzip")));
    return r.arrayBuffer().then(function (ab) {
      var a = new Uint8Array(ab), s = ""; for (var i = 0; i < a.length; i++) s += String.fromCharCode(a[i]); return btoa(s); });
  }
  function gunzText(b64) {
    var raw = atob(b64), u = new Uint8Array(raw.length); for (var i = 0; i < raw.length; i++) u[i] = raw.charCodeAt(i);
    return new Response(new Blob([u]).stream().pipeThrough(new DecompressionStream("gzip"))).arrayBuffer()
      .then(function (ab) { return new TextDecoder().decode(ab); });
  }
  function tutorialOff() {
    var cur; try { cur = localStorage.getItem(NS + "g"); } catch (e) { return Promise.resolve(); }
    if (typeof CompressionStream !== "function" || typeof DecompressionStream !== "function") return Promise.resolve();
    // No saved settings yet (new profile): a minimal record; the game fills every other setting with its normal default (tested).
    var p = cur ? Promise.resolve().then(function () { return gunzText(cur); }) : Promise.resolve("version:5023\ntutorialStep:none\n");
    return p.then(function (text) {
      var next = /^tutorialStep:[^\n]*/m.test(text) ? text.replace(/^tutorialStep:[^\n]*/m, "tutorialStep:none")
        : (!text || text.charAt(text.length - 1) === "\n" ? text : text + "\n") + "tutorialStep:none\n";
      // Native 26.3: -1 follows GUI Scale; 0 uses the separate debug Auto size.
      next = /^debugGuiScale:[^\n]*/m.test(next) ? next.replace(/^debugGuiScale:[^\n]*/m, "debugGuiScale:-1")
        : (next.charAt(next.length - 1) === "\n" ? next : next + "\n") + "debugGuiScale:-1\n";
      if (next === text && cur) return;
      return gzText(next).then(function (b64) {
        if (localStorage.getItem(NS + "g") !== cur) return;  // the game changed it meanwhile: leave it
        localStorage.setItem(NS + "g", b64); log("tutorial off; F3 follows GUI Scale");
      });
    });
  }

  // Never hold the game back for more than 4 s for the server list; the name step waits for the player.
  window.__lq263Ready = Promise.all([Promise.race([seedServers().catch(function (e) { log("seed: " + e); }),
    new Promise(function (r) { setTimeout(r, 4000); })]), nameStep().catch(function (e) { log("name: " + e); }),
    tutorialOff().catch(function (e) { log("tutorial: " + e); })]);

  // --- in-memory code patch: the client must not re-insert its pinned outside servers ---
  function hex(s) { var a = new Uint8Array(s.length / 2); for (var i = 0; i < a.length; i++) a[i] = parseInt(s.substr(i * 2, 2), 16); return a; }
  var done = typeof WeakSet === "function" ? new WeakSet() : null;
  window.__lq263PatchWasm = function (raw) {
    try {
      if (done && done.has(raw)) return raw;
      var u = raw instanceof Uint8Array ? raw : new Uint8Array(raw);
      var pats = PATCHES.map(function (p) { return { o: hex(p[0]), n: hex(p[1]), at: [] }; });
      var key = 0xf3, i = -1;  // every pattern contains 10 f3 08 (call 1139) at the same offset
      var k = 0; while (pats[0].o[k] !== 0x10 || pats[0].o[k + 1] !== key) k++;
      while ((i = u.indexOf(key, i + 1)) !== -1) {
        var s = i - k - 1;
        if (s < 0) continue;
        for (var j = 0; j < pats.length; j++) {
          var o = pats[j].o, m = true;
          for (var q = 0; q < o.length; q++) if (u[s + q] !== o[q]) { m = false; break; }
          if (m) pats[j].at.push(s);
        }
      }
      if (pats.some(function (p) { return p.at.length !== 1; })) { log("game code patch skipped (pattern not found exactly once)"); return raw; }
      pats.forEach(function (p) { u.set(p.n, p.at[0]); });
      if (done) done.add(raw);
      log("game code patched: no pinned outside servers");
    } catch (e) { log("game code patch failed: " + e); }
    return raw;
  };
})();
</script>
'''

ROUTE = '''MINECRAFT_263_LIVE = True


@app.get('/minecraft/263')
def minecraft_263_redirect():
    from flask import redirect
    return redirect('/minecraft/263/', code=301)


@app.get('/minecraft/263/')
def minecraft_263():
    from pathlib import Path
    from flask import send_file, abort
    asset = Path(__file__).resolve().parent / 'minecraft_game' / 'client263.html.gz'
    if not asset.is_file():
        abort(503, description='Minecraft 26.3 is not installed.')
    host = request.host
    wss = ["wss://" + host + "/eagler-relay"]
    if MINECRAFT_263_LIVE:
        wss.append("wss://" + host + "/mc")
    r = send_file(asset, mimetype='text/html', conditional=True, max_age=3600)
    r.headers['Content-Encoding'] = 'gzip'
    r.headers['X-Content-Type-Options'] = 'nosniff'
    r.headers['Referrer-Policy'] = 'no-referrer'
    # Only this site: blocks the client's analytics, its default outside servers and outside relays.
    r.headers['Content-Security-Policy'] = (
        "default-src 'none'; "
        "script-src 'self' 'unsafe-inline' 'unsafe-eval' 'wasm-unsafe-eval' blob: data:; "
        "worker-src 'self' blob: data:; "
        "connect-src 'self' " + " ".join(wss) + " blob: data:; "
        "img-src 'self' blob: data:; media-src 'self' blob: data:; font-src 'self' data:; "
        "style-src 'self' 'unsafe-inline'; "
        "frame-ancestors 'self'; base-uri 'none'; form-action 'none'")
    return r


'''
ROUTE_ANCHOR = "@app.get('/minecraft/health')"
START, END = '# --- minecraft 26.3 page (mc_263_page.py) ---', '# --- end minecraft 26.3 page ---'

ROW_112 = '<a class="row" href="/minecraft-1.12">Minecraft 1.12.2</a>'
ROW_OLD = '<a class="row" href="/minecraft/263/">Minecraft 26.3</a>'
ROW = '<a class="row" href="/minecraft-26.3">Minecraft 26.3</a>'
EMBED_112 = r"\'/minecraft-1.12\',"
EMBED_OLD = r"\'/minecraft/263/\',"
EMBED = r"\'/minecraft-26.3\',"

NOTE = ('<p class="muted" style="margin:10px 0 0">26.3 needs an up-to-date browser (Chrome or Edge 119+, Firefox 120+, '
        'Safari 18.2+) and a reasonably strong device. If it will not load, use <a href="/minecraft-1.12">Minecraft 1.12.2</a> '
        'or <a href="/minecraft">Minecraft 1.9.4</a>. All three play on Liquidity SMP. Singleplayer worlds, settings and '
        'packs are saved separately for each version.</p>')
PACKS = ('<section class="card" id="packsCard"><h2>Resource packs</h2>'
         '<p style="margin-top:0"><strong>26.3 packs coming soon.</strong></p>'
         '<p class="muted">The Liquidity packs (FPS Lite, FPS Ultra Lite, PvP Quality of Life, Loot Finder, Hide Ores, '
         'Ore Highlight, X-Ray Classic and X-Ray Outlines) are made for 1.9 and 1.12 and do not work on 26.3 yet. '
         'Until they are updated, use them on <a href="/minecraft-1.12">Minecraft 1.12.2</a> or '
         '<a href="/minecraft">Minecraft 1.9.4</a>. Fullbright is not available on 26.3 either: 26.3 resets the '
         'brightness to its normal maximum.</p></section>')
# Launcher "Performance profile" (C10): per browser, read by the game's device-profile block (PROFILE above).
PERF_START, PERF_END = '<!--perf-profile-->', '<!--/perf-profile-->'
PERF_HTML = (PERF_START + '<div style="margin:12px 0 0"><label for="perfProfile"><strong>Performance profile</strong></label> '
             '<select id="perfProfile" style="margin-left:6px;padding:5px 8px;border-radius:8px">'
             '<option value="auto">Auto (recommended)</option><option value="desktop">Desktop</option>'
             '<option value="desktop-low">Desktop-low (weak computers)</option></select>'
             '<p class="muted" id="perfStatus" style="margin:6px 0 0"></p></div>' + PERF_END)
PERF_JS_START, PERF_JS_END = '/*perf-profile*/', '/*/perf-profile*/'
PERF_JS = PERF_JS_START + r'''(()=>{'use strict';
const sel=document.getElementById('perfProfile'),st=document.getElementById('perfStatus');if(!sel||!st)return;
const K='liquidity263.perfProfile',LK='eaglercraft26.deviceProfile.v1',SK='liquidity263.stepDowns';
const get=k=>{try{return localStorage.getItem(k);}catch{return null;}};
const phone=/iPhone|iPad|iPod|Android|Mobi/.test(navigator.userAgent)||(/Macintosh/.test(navigator.userAgent)&&navigator.maxTouchPoints>1);
function show(){let v=get(K)||'auto';if(!['auto','desktop','desktop-low'].includes(v))v='auto';sel.value=v;
let L=null;try{L=JSON.parse(get(LK)||'null');}catch{}
let t;if(phone)t='Phones and tablets always use Auto.';
else if(v==='desktop')t='Desktop: your screen’s full sharpness and as many chunk-building workers as your computer allows.';
else if(v==='desktop-low')t='Desktop-low: 1 chunk-building worker and lower sharpness. For weak computers.';
else if(L&&L.to)t='Auto: this browser is stepped down to '+L.to+' since a start-up crash on '+new Date(L.at).toLocaleString()+'. On a strong computer that ends after one good start or 24 hours. Choose Desktop to end it now.';
else t='Auto: the game picks the profile for this device.';
st.textContent=t+(phone?'':' Applies the next time you launch.');}
sel.addEventListener('change',()=>{try{localStorage.setItem(K,sel.value);localStorage.removeItem(LK);localStorage.removeItem(SK);}catch{}show();});
show();})();
''' + PERF_JS_END + '\n'


def add_perf_ui(P, L):
    """Add (or refresh) the Performance profile row on the 26.3 page and its script in launcher.js. Idempotent."""
    if PERF_START in P:
        a = P.index(PERF_START); b = P.index(PERF_END, a) + len(PERF_END)
        P = P[:a] + PERF_HTML + P[b:]
    else:
        need(P.count(NOTE) == 1, '26.3 browser note not found once on the 26.3 page.')
        P = P.replace(NOTE, NOTE + PERF_HTML)
    if PERF_JS_START in L:
        a = L.index(PERF_JS_START); b = L.index(PERF_JS_END, a) + len(PERF_JS_END)
        while L[b:b + 1] == '\n':
            b += 1
        L = L[:a] + PERF_JS + L[b:]
    else:
        L = (L if L.endswith('\n') else L + '\n') + PERF_JS
    return P, L


def patch_perf_ui_live(s):
    """--perf-ui: change only the two live 26.3 constants (keeps every later patch to the page and launcher)."""
    out = s
    for name in ('MINECRAFT_263_PAGE', 'MINECRAFT_263_LAUNCHER'):
        need(s.count('\n' + name + ' = ') == 1, '%s not found exactly once (run without --perf-ui first).' % name)
    P, L = const(s, 'MINECRAFT_263_PAGE'), const(s, 'MINECRAFT_263_LAUNCHER')
    P2, L2 = add_perf_ui(P, L)
    for name, old, new in (('MINECRAFT_263_PAGE', P, P2), ('MINECRAFT_263_LAUNCHER', L, L2)):
        i = out.index('\n' + name + ' = ') + 1
        j = out.index('\n', i)
        out = out[:i] + name + ' = ' + repr(new) + out[j:]
    need(const(out, 'MINECRAFT_263_PAGE') == P2 and const(out, 'MINECRAFT_263_LAUNCHER') == L2, 'Round-trip check failed.')
    return out


PAGE_REPS = [
    ('<title>Liquidity â€” Minecraft 1.12.2</title>', '<title>Liquidity â€” Minecraft 26.3</title>'),
    ('<h1>Minecraft 1.12.2</h1>', '<h1>Minecraft 26.3</h1>'),
    ('<small>Eaglercraft 1.12.2 Â· browser edition (WASM)</small>', '<small>Eaglercraft 26.3 Â· browser edition (WASM-GC)</small>'),
    ('<script src="/minecraft-1.12/launcher.js">', '<script src="/minecraft-26.3/launcher.js">'),
    ('<li>Press <strong>Esc</strong> and choose <strong>Invite</strong>.</li>'
     '<li>Choose your world settings, then press <strong>Start Shared World</strong>.</li>'
     '<li>Send your friends the <strong>join code</strong> shown in game chat. Keep the world open while they play.</li>',
     '<li>Press <strong>Esc</strong> and choose <strong>World Optionsâ€¦</strong>.</li>'
     '<li>Set <strong>Relay LAN</strong> to <strong>ON</strong> and press <strong>Apply Changes</strong>.</li>'
     '<li>Send your friends the <strong>join code</strong> shown in game chat (press <strong>T</strong> to see it again). '
     'Keep the world open while they play.</li>'),
    ('<li>Choose <strong>Multiplayer â†’ Direct Connect â†’ Join Shared World</strong>.</li>',
     '<li>Choose <strong>Singleplayer â†’ Join LAN World</strong>.</li>'),
    ('<p>This game comes with the Liquidity relay as its default. If you previously changed relays, open '
     '<strong>Multiplayer â†’ Network Settings</strong>, add this address and select it as the primary/default relay '
     'on both devices.</p>',
     '<p>This page makes the Liquidity relay the gameâ€™s only relay every time it starts. You can see it under '
     '<strong>Multiplayer â†’ Relays</strong> (top left).</p>'),
]
LAUNCHER_REPS = [("new URL('/minecraft/beta/',location.href)", "new URL('/minecraft/263/',location.href)")]
FULLBRIGHT_RE = re.compile(r"const fbKey=.*?fbApply\(\)\.catch\(\(\)=>\{\}\)\.finally\(fbShow\);\n")


def need(cond, msg):
    if not cond:
        sys.exit(msg + ' Nothing changed.')


def const(s, name):
    i = s.index('\n' + name + ' = ') + 1
    j = s.index('\n', i)
    return ast.literal_eval(s[i:j].split('=', 1)[1].strip())


def load_game():
    raw = open(SRC, 'rb').read()
    need(hashlib.sha256(raw).hexdigest() == ZIP_SHA, 'Fingerprint mismatch: not the official eaglercraft-26.3-d1f498e8-660812af.zip.')
    z = zipfile.ZipFile(io.BytesIO(raw))
    infos = z.infolist()
    need(len(infos) == 1 and infos[0].filename == HTML_NAME and infos[0].file_size == HTML_SIZE,
         'Zip contents are not exactly %s (%d bytes).' % (HTML_NAME, HTML_SIZE))
    html = z.read(infos[0])
    need(len(html) == HTML_SIZE and hashlib.sha256(html).hexdigest() == HTML_SHA, 'Game file fingerprint mismatch.')
    return html.decode('utf-8')


def patch_game(html):
    for name, anchor in (('launch options', OPTS_ANCHOR), ('game code hand-off', WASM_ANCHOR),
                         ('boot', BOOT_ANCHOR), ('module script', MODULE_ANCHOR), ('device profile', PROFILE_ANCHOR)):
        need(html.count(anchor) == 1, 'Game %s anchor not found exactly once.' % name)
    html = html.replace(PROFILE_ANCHOR, PROFILE)
    html = html.replace(OPTS_ANCHOR, OPTS)
    html = html.replace(WASM_ANCHOR, WASM_HOOK)
    html = html.replace(BOOT_ANCHOR, BOOT_WAIT + BOOT_ANCHOR)
    pats = '[' + ', '.join('["%s", "%s"]' % p for p in WASM_PATCHES) + ']'
    html = html.replace(MODULE_ANCHOR, PRESTART.replace('__PATCHES__', pats) + MODULE_ANCHOR)
    return html


def build_page(s):
    need('def minecraft_112_home(' in s, 'The /minecraft-1.12 page is missing (run mc_112_page.py first).')
    P = const(s, 'MINECRAFT_112_PAGE')
    L = const(s, 'MINECRAFT_112_LAUNCHER')
    for a, b in PAGE_REPS:
        need(P.count(a) == 1, 'Expected text not found once on the 1.12 page: %r.' % a[:70])
        P = P.replace(a, b)
    m = re.search(r'<p class="muted" style="margin:10px 0 0">1\.12\.2 needs an up-to-date browser.*?</p>', P, re.S)
    need(m is not None, 'Browser note not found on the 1.12 page.')
    P = P[:m.start()] + NOTE + P[m.end():]
    m = re.search(r'<section class="card" id="packsCard">.*?</section>', P, re.S)
    need(m is not None, 'Resource-pack card not found on the 1.12 page.')
    P = P[:m.start()] + PACKS + P[m.end():]
    need('id="fbToggle"' not in P, 'Fullbright still on the page.')
    for a, b in LAUNCHER_REPS:
        need(L.count(a) == 1, 'Expected text not found once in the 1.12 launcher: %r.' % a[:60])
        L = L.replace(a, b)
    L, n = FULLBRIGHT_RE.subn('', L)
    need(n == 1 and 'fbToggle' not in L, 'Fullbright code not found once in the 1.12 launcher.')
    P, L = add_perf_ui(P, L)
    return (START + '\nMINECRAFT_263_PAGE = ' + repr(P) + '\nMINECRAFT_263_LAUNCHER = ' + repr(L) + '''

@app.get('/minecraft-26.3')
@app.get('/minecraft-26.3/')
def minecraft_263_home():
    response = app.response_class(MINECRAFT_263_PAGE, mimetype='text/html')
    response.headers['Cache-Control'] = 'no-store'
    return response


@app.get('/minecraft-26.3/launcher.js')
def minecraft_263_launcher():
    response = app.response_class(MINECRAFT_263_LAUNCHER, mimetype='application/javascript')
    response.headers['Cache-Control'] = 'no-cache'
    return response
''' + END + '\n\n')


def patch_app(s):
    need(s.count(ROUTE_ANCHOR) == 1, 'Route anchor not found exactly once.')
    # 1) game route (/minecraft/263/), live
    if 'def minecraft_263(' in s:
        if 'MINECRAFT_263_LIVE = False' in s:
            need(s.count('MINECRAFT_263_LIVE = False') == 1, 'MINECRAFT_263_LIVE flag not found exactly once.')
            s = s.replace('MINECRAFT_263_LIVE = False', 'MINECRAFT_263_LIVE = True')
        need(s.count('MINECRAFT_263_LIVE = True') == 1, 'MINECRAFT_263_LIVE flag not found exactly once.')
    else:
        s = s.replace(ROUTE_ANCHOR, ROUTE + ROUTE_ANCHOR)
    # 2) the page + launcher, rebuilt from the 1.12 page every run
    block = build_page(s)
    if START in s:
        a = s.index(START)
        b = s.index(END, a) + len(END)
        while s[b:b + 1] == '\n':
            b += 1
        s = s[:a] + block + s[b:]
    else:
        s = s.replace(ROUTE_ANCHOR, block + ROUTE_ANCHOR)
    # 3) chat sidebar row and in-chat app list
    if ROW not in s:
        if ROW_OLD in s:
            need(s.count(ROW_OLD) == 1, 'Old sidebar row found more than once.')
            s = s.replace(ROW_OLD, ROW)
        else:
            need(s.count(ROW_112) == 1, 'Sidebar anchor not found exactly once.')
            s = s.replace(ROW_112, ROW + ROW_112)
    if EMBED not in s:
        if EMBED_OLD in s:
            need(s.count(EMBED_OLD) == 1, 'Old chat embed entry found more than once.')
            s = s.replace(EMBED_OLD, EMBED)
        else:
            need(s.count(EMBED_112) == 1, 'Chat embed anchor not found exactly once.')
            s = s.replace(EMBED_112, EMBED + EMBED_112)
    return s


def main():
    html = patch_game(load_game())
    game_only = '--game-only' in sys.argv   # regenerate client263.html.gz only; leave flask_app.py (page, launcher, routes) alone
    app = os.path.join(SITE, 'flask_app.py')
    s = open(app, encoding='utf-8').read()
    perf_only = '--perf-ui' in sys.argv     # with --game-only: also add only the launcher's Performance profile row
    new = (patch_perf_ui_live(s) if perf_only else s) if game_only else patch_app(s)   # validates anchors before any write
    compile(new, app, 'exec')   # validate Python before changing either generated file
    out = os.path.join(SITE, 'minecraft_game', 'client263.html.gz')
    data = gzip.compress(html.encode('utf-8'), compresslevel=6, mtime=0)
    if not (os.path.exists(out) and open(out, 'rb').read() == data):
        if os.path.exists(out) and not os.path.exists(out + '.bak-mc263-tab'):
            shutil.copy2(out, out + '.bak-mc263-tab')
        with open(out + '.tmp', 'wb') as fh:
            fh.write(data)
        shutil.move(out + '.tmp', out)
        print('game: patched and saved', out)
    else:
        print('game: already up to date')
    if new == s:
        print('app: already up to date')
        return
    bak = app + ('.bak-perfprofile' if game_only else '.bak-mc263-tab')
    if not os.path.exists(bak):
        shutil.copy2(app, bak)
    with open(app + '.tmp', 'w', encoding='utf-8') as fh:
        fh.write(new)
    py_compile.compile(app + '.tmp', doraise=True)
    shutil.move(app + '.tmp', app)
    print('app: /minecraft-26.3 page + launcher, game route, sidebar row and chat app entry are up to date')


if __name__ == '__main__':
    main()
    print('Done. Now run: docker restart liquidity_web')
