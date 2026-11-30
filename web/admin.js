/* E-Train Tracking — Admin Dashboard (master-prompt §17).
 *
 * Plain static ES module, no build step. Served by Firebase Hosting from /web.
 * Firebase JS SDK v11.0.2 pinned via CDN. All reads go through the Firestore
 * SDK with the signed-in user's ID token, so firestore.rules is the real
 * enforcement — this file only hides UI the role should not use.
 *
 * SECURITY (from the master prompt, enforced here + in the backend):
 * - Roles live ONLY as the `role` custom claim on the Auth user. The client
 *   NEVER assigns roles. The only role change path is the Worker's
 *   POST /api/admin/set-role (see setUserRoleFn below): it checks the
 *   caller's token role === 'SUPER_ADMIN'. NOTE (build #24): a Worker
 *   cannot set Auth custom claims with a user ID token (Identity Toolkit
 *   returns 400 INSUFFICIENT_PERMISSION) — until that is solved, the
 *   endpoint answers 501 and role changes go through Muse's admin access
 *   (ADC) or the Firebase Console.
 * - After a role change the target user must sign out and back in (or refresh
 *   the token) before the new claim appears in their ID token.
 * - Firestore rules remain the authority: e.g. dataSources writes are
 *   SUPER_ADMIN-only, rewards/systemLogs writes are denied for everyone.
 *
 * ROLE → SECTION MAPPING (decided from firestore.rules; the sidebar is
 * deliberately stricter than the rules in places — least privilege — and the
 * rules still enforce every write):
 *   SUPER_ADMIN   : all 20 sections, every action.
 *   COUNTRY_ADMIN : overview, countries, operators, trains, stations, routes,
 *                   timetables, api-health, gps, live, moderation, lostfound,
 *                   translations, rewards, analytics, usage. (No data-source
 *                   edits, no user management, no audit/logs/settings.)
 *   DATA_MANAGER  : overview, countries, operators, datasources (view only),
 *                   api-health, trains, stations, routes, timetables, gps,
 *                   live, analytics, usage. (No moderation, users, rewards,
 *                   translations, security, logs, settings.)
 *   MODERATOR     : overview, moderation, lostfound, gps, live, analytics.
 *   SUPPORT       : overview, moderation, lostfound, translations, live,
 *                   analytics.
 *   USER / signed-out: access-denied view (or sign-in view).
 * Write rights inside a visible section follow the rules: reference data
 * (countries/operators/trains/stations/routes/timetables/translations) is
 * isAnyAdmin; dataSources + systemSettings are SUPER_ADMIN only; rewards,
 * audit logs and live positions are read-only for everyone.
 */

import { initializeApp } from "https://www.gstatic.com/firebasejs/11.0.2/firebase-app.js";
import {
  getAuth, onAuthStateChanged, signInWithEmailAndPassword,
  signInWithPopup, GoogleAuthProvider, signOut,
} from "https://www.gstatic.com/firebasejs/11.0.2/firebase-auth.js";
import {
  getFirestore, collection, doc, getDoc, getDocs, getCountFromServer,
  query, orderBy, limit, startAfter, setDoc, updateDoc, deleteDoc,
  collectionGroup, Timestamp,
} from "https://www.gstatic.com/firebasejs/11.0.2/firebase-firestore.js";
import { firebaseConfig } from "./admin-config.js";

/* ---------- app / services ---------- */
const app = initializeApp(firebaseConfig);
const auth = getAuth(app);
const db = getFirestore(app);
// Server API (build #24): the Cloud Functions backend cannot deploy on the
// free Spark plan, so the server is a free Cloudflare Worker. Role changes
// go to POST /api/admin/set-role with the signed-in user's ID token.
// TODO (build #24 follow-up): replace REPLACE-WITH-DEPLOYED-SUBDOMAIN with
// the deployed Worker's workers.dev subdomain after the deploy token is
// minted and the Worker is live. Do not ship the dashboard with this
// placeholder URL.
const WORKER_URL = "https://etrain-tracking.REPLACE-WITH-DEPLOYED-SUBDOMAIN.workers.dev";
async function setUserRoleFn({ uid, role }) {
  const token = await auth.currentUser.getIdToken();
  const res = await fetch(`${WORKER_URL}/api/admin/set-role`, {
    method: "POST",
    headers: { "Content-Type": "application/json", Authorization: `Bearer ${token}` },
    body: JSON.stringify({ uid, role }),
  });
  const data = await res.json().catch(() => ({}));
  if (!res.ok) throw new Error(data.error || `Role change failed (HTTP ${res.status})`);
  return { data };
}

const ROLES = ["SUPER_ADMIN", "COUNTRY_ADMIN", "DATA_MANAGER", "MODERATOR", "SUPPORT", "USER"];
const ROLE_LABEL = {
  SUPER_ADMIN: "Super Admin", COUNTRY_ADMIN: "Country Admin",
  DATA_MANAGER: "Data Manager", MODERATOR: "Moderator",
  SUPPORT: "Support Agent", USER: "Regular User",
};

/* The 20 dashboard sections, in the master-prompt order. */
const SECTIONS = [
  { id: "overview",     title: "Global overview" },
  { id: "countries",    title: "Country management" },
  { id: "operators",    title: "Railway operator management" },
  { id: "datasources",  title: "Data source registry" },
  { id: "apihealth",    title: "API health monitor" },
  { id: "trains",       title: "Train management" },
  { id: "stations",     title: "Station management" },
  { id: "routes",       title: "Route management" },
  { id: "timetables",   title: "Timetable imports" },
  { id: "gps",          title: "GPS reports" },
  { id: "live",         title: "Live tracking monitor" },
  { id: "moderation",   title: "Community moderation" },
  { id: "users",        title: "User management" },
  { id: "rewards",      title: "Rewards management" },
  { id: "lostfound",    title: "Lost and found moderation" },
  { id: "translations", title: "Translation management" },
  { id: "analytics",    title: "Analytics" },
  { id: "security",     title: "Security audit" },
  { id: "logs",         title: "System logs" },
  { id: "usage",        title: "Usage and cost monitoring" },
];
const ALL_SECTIONS = SECTIONS.map((s) => s.id);

/* Which sections each role may open. Sections not listed are hidden. */
const SECTION_ACCESS = {
  SUPER_ADMIN: ALL_SECTIONS,
  COUNTRY_ADMIN: ["overview", "countries", "operators", "trains", "stations",
    "routes", "timetables", "apihealth", "gps", "live", "moderation",
    "lostfound", "translations", "rewards", "analytics", "usage"],
  DATA_MANAGER: ["overview", "countries", "operators", "datasources",
    "apihealth", "trains", "stations", "routes", "timetables", "gps",
    "live", "analytics", "usage"],
  MODERATOR: ["overview", "moderation", "lostfound", "gps", "live", "analytics"],
  SUPPORT: ["overview", "moderation", "lostfound", "translations", "live", "analytics"],
  USER: [],
};

const PAGE_SIZE = 50; // hard cap per page — no unlimited listeners anywhere

const state = { user: null, role: "USER", email: "", route: "overview" };

/* ---------- tiny DOM helpers ---------- */
const $ = (sel, root = document) => root.querySelector(sel);
const view = () => $("#view");
function esc(v) {
  return String(v ?? "").replace(/[&<>"']/g, (c) => ({
    "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;",
  }[c]));
}
function fmtTime(v) {
  if (!v) return "—";
  try {
    const d = v.toDate ? v.toDate() : new Date(v);
    if (isNaN(d)) return "—";
    return d.toLocaleString("en-GB", { dateStyle: "medium", timeStyle: "short" });
  } catch { return "—"; }
}
function fmtAgo(v) {
  if (!v) return "—";
  const ms = (v.toDate ? v.toDate() : new Date(v)).getTime() - Date.now();
  const s = Math.round(-ms / 1000);
  if (s < 60) return s + "s ago";
  if (s < 3600) return Math.floor(s / 60) + "m ago";
  if (s < 86400) return Math.floor(s / 3600) + "h ago";
  return Math.floor(s / 86400) + "d ago";
}
function toast(msg, isErr = false) {
  const t = $("#toast");
  t.textContent = msg;
  t.classList.toggle("err", isErr);
  t.classList.remove("hidden");
  clearTimeout(t._h);
  t._h = setTimeout(() => t.classList.add("hidden"), 4200);
}
function levelBadge(level) {
  const map = {
    OFFICIAL_LIVE: ["b-green", "Official live"],
    COMMUNITY_LIVE: ["b-blue", "Community live"],
    SCHEDULE_ESTIMATED: ["b-amber", "Schedule est."],
    STALE_DATA: ["b-orange", "Stale"],
    NOT_AVAILABLE: ["b-grey", "Unavailable"],
  };
  const [cls, label] = map[level] || ["b-grey", level || "—"];
  return `<span class="badge ${cls}">${esc(label)}</span>`;
}
function statusBadge(s) {
  const map = {
    OPEN: "b-green", CLAIMED: "b-blue", RESOLVED: "b-grey",
    accepted: "b-green", pending: "b-amber", rejected: "b-red",
    resolved: "b-grey", open: "b-amber",
  };
  return `<span class="badge ${map[s] || "b-grey"}">${esc(s || "—")}</span>`;
}
function emptyState(title, body) {
  return `<div class="card"><div class="empty"><b>${esc(title)}</b>${esc(body)}</div></div>`;
}
function note(html) { return `<div class="note">${html}</div>`; }

/* ---------- modal ---------- */
let modalResolve = null;
function openModal(title, bodyHtml, okLabel = "Save") {
  $("#modalTitle").textContent = title;
  $("#modalBody").innerHTML = bodyHtml;
  $("#modalOk").textContent = okLabel;
  $("#modalWrap").classList.remove("hidden");
  return new Promise((resolve) => { modalResolve = resolve; });
}
function closeModal(result) {
  $("#modalWrap").classList.add("hidden");
  if (modalResolve) { const r = modalResolve; modalResolve = null; r(result); }
}
$("#modalCancel").addEventListener("click", () => closeModal(null));
$("#modalOk").addEventListener("click", () => closeModal(true));
$("#modalWrap").addEventListener("click", (e) => {
  if (e.target.id === "modalWrap") closeModal(null);
});

/* Confirm dialog. Returns true when the user confirms. */
async function confirmDlg(title, text, okLabel = "Confirm") {
  const ok = await openModal(title, `<p class="muted">${esc(text)}</p>`, okLabel);
  return !!ok;
}

/* Generic doc form: fields = [{key, label, type:'text'|'select'|'number'|'checkbox'|'textarea', options?, value}] */
function formHtml(fields) {
  return fields.map((f) => {
    if (f.type === "select") {
      return `<label>${esc(f.label)}<select data-k="${esc(f.key)}">${f.options.map((o) =>
        `<option value="${esc(o)}" ${o === f.value ? "selected" : ""}>${esc(o)}</option>`).join("")}</select></label>`;
    }
    if (f.type === "checkbox") {
      return `<label><input type="checkbox" data-k="${esc(f.key)}" ${f.value ? "checked" : ""} style="width:auto;margin-right:8px" />${esc(f.label)}</label>`;
    }
    if (f.type === "textarea") {
      return `<label>${esc(f.label)}<textarea data-k="${esc(f.key)}">${esc(f.value ?? "")}</textarea></label>`;
    }
    return `<label>${esc(f.label)}<input data-k="${esc(f.key)}" type="${f.type || "text"}" value="${esc(f.value ?? "")}" /></label>`;
  }).join("");
}
function readForm(root) {
  const out = {};
  root.querySelectorAll("[data-k]").forEach((el) => {
    if (el.type === "checkbox") out[el.dataset.k] = el.checked;
    else if (el.type === "number") out[el.dataset.k] = el.value === "" ? null : Number(el.value);
    else out[el.dataset.k] = el.value;
  });
  return out;
}

/* ---------- shared list rendering (paged, 50/page, no live listeners) ---------- */
/* fetchPage(q, cursor) -> {docs, last, done}. Renders a table with a Load-more
   pager. `columns` = [{key, label, render?}]; `actions` = fn(doc) -> buttons html. */
async function renderPaged({ q, columns, actions, emptyTitle, emptyBody, filterFn, onPaint }) {
  let docs = [];
  let last = null;
  let done = false;
  const host = document.createElement("div");

  async function loadMore() {
    if (done) return;
    let qq = q;
    if (last) qq = query(q, startAfter(last));
    const snap = await getDocs(qq);
    let page = snap.docs.map((d) => ({ id: d.id, ...d.data() }));
    if (filterFn) page = page.filter(filterFn);
    docs = docs.concat(page);
    last = snap.docs[snap.docs.length - 1] || null;
    done = snap.docs.length < PAGE_SIZE;
    paint();
  }
  function paint() {
    if (!docs.length) {
      host.innerHTML = emptyState(emptyTitle, emptyBody);
      return;
    }
    host.innerHTML = `<div class="table-wrap"><table><thead><tr>${
      columns.map((c) => `<th>${esc(c.label)}</th>`).join("")
    }${actions ? "<th></th>" : ""}</tr></thead><tbody>${
      docs.map((d) => `<tr>${columns.map((c) =>
        `<td>${c.render ? c.render(d) : esc(d[c.key])}</td>`).join("")}${
        actions ? `<td><div class="row-actions">${actions(d)}</div></td>` : ""}</tr>`).join("")
    }</tbody></table></div>
    <div class="pager"><span>${docs.length} shown</span>
      ${done ? "" : `<button class="btn sm" data-more>Load more</button>`}</div>`;
    const more = host.querySelector("[data-more]");
    if (more) more.addEventListener("click", () => loadMore().catch((e) => toast(errText(e), true)));
    if (onPaint) onPaint(host);
  }
  host.innerHTML = `<div class="card"><div class="empty">Loading…</div></div>`;
  try { await loadMore(); } catch (e) { host.innerHTML = errCard(e); }
  return host;
}
function errText(e) {
  const code = e && e.code ? ` (${e.code})` : "";
  return (e && e.message ? e.message : String(e)) + code;
}
function errCard(e) {
  const denied = e && /permission-denied|PERMISSION_DENIED/i.test(String(e.code || e.message));
  return emptyState(
    denied ? "Not allowed by Firestore rules" : "Could not load this section",
    denied
      ? "Your role may not read this collection. The rules — not this page — enforce access."
      : errText(e));
}
/* Safe document count (respects rules; shows "—" when the role may not read). */
async function safeCount(collName) {
  try {
    const s = await getCountFromServer(collection(db, collName));
    return String(s.data().count);
  } catch { return "—"; }
}
function canWriteSection(sectionId) {
  if (state.role === "SUPER_ADMIN") return true;
  if (sectionId === "datasources" || sectionId === "users") return false;
  return state.role !== "USER";
}

/* ---------- auth ---------- */
function showOnly(id) {
  ["app", "authView", "deniedView"].forEach((x) => $("#" + x).classList.toggle("hidden", x !== id));
}

onAuthStateChanged(auth, async (user) => {
  if (!user) {
    state.user = null; state.role = "USER"; state.email = "";
    showOnly("authView");
    return;
  }
  state.user = user;
  state.email = user.email || user.uid;
  try {
    // Force a token refresh so a freshly granted `role` claim shows up.
    const tok = await user.getIdTokenResult(true);
    state.role = tok.claims.role || "USER";
  } catch (e) {
    state.role = "USER";
    toast("Could not read your role claim: " + errText(e), true);
  }
  if (state.role === "USER" || !SECTION_ACCESS[state.role]) {
    $("#deniedEmail").textContent = state.email;
    showOnly("deniedView");
    return;
  }
  $("#userChip").textContent = state.email;
  $("#roleChip").textContent = ROLE_LABEL[state.role] || state.role;
  buildNav();
  showOnly("app");
  route();
});

$("#loginForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const err = $("#loginError");
  err.classList.add("hidden");
  try {
    await signInWithEmailAndPassword(auth, $("#loginEmail").value.trim(), $("#loginPass").value);
  } catch (ex) {
    err.textContent = "Sign-in failed: " + errText(ex);
    err.classList.remove("hidden");
  }
});
$("#btnGoogle").addEventListener("click", async () => {
  const err = $("#loginError");
  err.classList.add("hidden");
  try {
    await signInWithPopup(auth, new GoogleAuthProvider());
  } catch (ex) {
    err.textContent = "Google sign-in failed: " + errText(ex);
    err.classList.remove("hidden");
  }
});
async function doSignOut() { await signOut(auth); }
$("#btnSignOut").addEventListener("click", doSignOut);
$("#btnDeniedSignOut").addEventListener("click", doSignOut);
$("#navToggle").addEventListener("click", () => $("#sidebar").classList.toggle("open"));

/* ---------- router + nav ---------- */
function allowedSections() {
  return SECTIONS.filter((s) => (SECTION_ACCESS[state.role] || []).includes(s.id));
}
function buildNav() {
  $("#nav").innerHTML = allowedSections().map((s) =>
    `<a href="#/${s.id}" data-nav="${s.id}">${esc(s.title)}</a>`).join("");
}
function route() {
  const id = (location.hash.replace(/^#\/?/, "") || "overview").split("?")[0];
  const sec = SECTIONS.find((s) => s.id === id);
  const allowed = (SECTION_ACCESS[state.role] || []).includes(id);
  if (!sec || !allowed) {
    if (location.hash !== "#/overview") { location.hash = "#/overview"; return; }
  }
  state.route = sec ? sec.id : "overview";
  $("#pageTitle").textContent = sec ? sec.title : "Overview";
  document.querySelectorAll("#nav a").forEach((a) =>
    a.classList.toggle("active", a.dataset.nav === state.route));
  $("#sidebar").classList.remove("open");
  const render = SECTION_RENDER[state.route] || renderOverview;
  view().innerHTML = "";
  render(view()).catch((e) => { view().innerHTML = errCard(e); });
}
window.addEventListener("hashchange", route);

/* ---------- section: overview ---------- */
async function renderOverview(root) {
  root.innerHTML = `<div class="grid" id="ovStats"></div><div id="ovBody"></div>`;
  const stats = $("#ovStats", root);
  const counts = await Promise.all([
    safeCount("countries"), safeCount("railOperators"), safeCount("globalRoutes"),
    safeCount("globalLivePositions"), safeCount("globalGpsReports"),
    safeCount("lostFound"), safeCount("adminAuditLogs"),
  ]);
  const [c, o, r, lp, gps, lf, audit] = counts;
  stats.innerHTML = [
    ["Countries", c, ""], ["Operators", o, ""], ["Routes", r, ""],
    ["Live positions", lp, ""], ["GPS reports", gps, ""],
    ["Lost & found items", lf, ""], ["Audit log entries", audit, ""],
  ].map(([l, v, w]) => `<div class="stat ${w}"><div class="n">${esc(v)}</div><div class="l">${esc(l)}</div></div>`).join("");

  const body = $("#ovBody", root);
  body.innerHTML = note("<b>What this dashboard is:</b> live Firestore data for the " +
    "collections the app actually uses. Counts marked “—” mean your role may not read " +
    "that collection (Firestore rules), not that it is empty. Known live data today: " +
    "61 countries, 81 operators, 5 Bangladesh routes. Most other collections are " +
    "empty until the app or a feed writes them — empty states below say so plainly.");
  // Latest audit entries, as a quick activity feed.
  const feed = document.createElement("div");
  body.appendChild(feed);
  try {
    const snap = await getDocs(query(collection(db, "adminAuditLogs"), orderBy("at", "desc"), limit(8)));
    if (!snap.empty) {
      feed.innerHTML = `<div class="card"><h2>Latest admin activity</h2><table><thead><tr>
        <th>When</th><th>Action</th><th>Target</th><th>By</th></tr></thead><tbody>${
        snap.docs.map((d) => { const x = d.data(); return `<tr>
          <td>${fmtTime(x.at)}</td><td>${esc(x.action || "—")}</td>
          <td>${esc(x.uid || x.role || "—")}</td><td>${esc((x.by || "").slice(0, 12))}</td></tr>`; }).join("")
      }</tbody></table></div>`;
    } else {
      feed.innerHTML = emptyState("No admin activity yet",
        "adminAuditLogs is empty. Role changes made through User management will appear here.");
    }
  } catch (e) { feed.innerHTML = errCard(e); }
}

/* ---------- section: countries ---------- */
/* countries docs (seeded from functions/src/data/countries.json):
   {iso, nameEn, nameLocal, region, flag, languages[], currency, timezones[],
    aliases[], coverage{level, sourceIds[], notes}, operators[] (embedded)} */
async function renderCountries(root) {
  root.innerHTML = `<div class="toolbar">
      <input id="q" placeholder="Filter by name, ISO or region…" />
      <button class="btn primary" id="btnAdd">+ Add country</button>
    </div><div id="list"></div>`;
  const host = $("#list", root);
  let all = [];
  try {
    const snap = await getDocs(query(collection(db, "countries"), orderBy("nameEn"), limit(PAGE_SIZE)));
    all = snap.docs.map((d) => ({ id: d.id, ...d.data() }));
  } catch (e) { host.innerHTML = errCard(e); return; }
  const paint = () => {
    const q = $("#q", root).value.trim().toLowerCase();
    const rows = all.filter((d) => !q || [d.nameEn, d.nameLocal, d.iso, d.region]
      .join(" ").toLowerCase().includes(q));
    if (!rows.length) {
      host.innerHTML = emptyState("No countries match",
        all.length ? "Try a different filter." : "The countries collection is empty — run the Firestore seeder first.");
      return;
    }
    host.innerHTML = `<div class="card table-wrap"><table><thead><tr>
      <th>ISO</th><th>Name</th><th>Local name</th><th>Region</th><th>Coverage</th><th></th>
      </tr></thead><tbody>${rows.map((d) => `<tr>
      <td><b>${esc(d.iso || d.id)}</b></td><td>${esc(d.nameEn || "—")}</td>
      <td>${esc(d.nameLocal || "—")}</td><td>${esc(d.region || "—")}</td>
      <td>${levelBadge(d.coverage && d.coverage.level)}</td>
      <td><div class="row-actions">
        <button class="btn sm" data-edit="${esc(d.id)}">Edit</button>
        <button class="btn sm danger" data-del="${esc(d.id)}">Delete</button>
      </div></td></tr>`).join("")}</tbody></table></div>
    <p class="muted small">${rows.length} of ${all.length} countries shown (page limit ${PAGE_SIZE}).</p>`;
    host.querySelectorAll("[data-edit]").forEach((b) => b.addEventListener("click", () => editCountry(b.dataset.edit)));
    host.querySelectorAll("[data-del]").forEach((b) => b.addEventListener("click", () => deleteDocFlow("countries", b.dataset.del, "country")));
  };
  $("#q", root).addEventListener("input", paint);
  $("#btnAdd", root).addEventListener("click", () => editCountry(null));
  paint();

  async function editCountry(id) {
    if (!canWriteSection("countries")) return toast("Your role may not edit countries.", true);
    const d = id ? all.find((x) => x.id === id) : {};
    const ok = await openModal(id ? "Edit country" : "Add country", formHtml([
      { key: "iso", label: "ISO code (2 letters, also the document ID)", value: d.iso || d.id || "" },
      { key: "nameEn", label: "Name (English)", value: d.nameEn || "" },
      { key: "nameLocal", label: "Name (local)", value: d.nameLocal || "" },
      { key: "region", label: "Region", value: d.region || "" },
      { key: "currency", label: "Currency code", value: d.currency || "" },
      { key: "coverageLevel", label: "Coverage level", type: "select",
        options: ["OFFICIAL_LIVE", "PARTIAL_LIVE", "COMMUNITY_LIVE", "SCHEDULE_ESTIMATED", "NOT_AVAILABLE"],
        value: (d.coverage && d.coverage.level) || "NOT_AVAILABLE" },
      { key: "coverageNotes", label: "Coverage notes", type: "textarea",
        value: (d.coverage && d.coverage.notes) || "" },
    ]));
    if (!ok) return;
    const v = readForm($("#modalBody"));
    const iso = (v.iso || "").trim().toUpperCase();
    if (!iso || !v.nameEn) return toast("ISO code and English name are required.", true);
    try {
      const data = {
        iso, nameEn: v.nameEn.trim(), nameLocal: v.nameLocal.trim(), region: v.region.trim(),
        currency: v.currency.trim(),
        coverage: { ...(d.coverage || {}), level: v.coverageLevel, notes: v.coverageNotes.trim() },
      };
      await setDoc(doc(db, "countries", iso), data, { merge: true });
      toast(id ? "Country updated." : "Country added.");
      route();
    } catch (e) { toast("Save failed: " + errText(e), true); }
  }
}

async function deleteDocFlow(collName, id, label) {
  if (!await confirmDlg("Delete " + label, `Delete “${id}” from ${collName}? This cannot be undone.`, "Delete")) return;
  try {
    await deleteDoc(doc(db, collName, id));
    toast(label + " deleted.");
    route();
  } catch (e) { toast("Delete failed: " + errText(e), true); }
}

/* ---------- section: operators ---------- */
/* railOperators docs (seeded from the operators embedded in countries.json):
   {id, name, type} — type is e.g. "national". countryIso is shown when present. */
async function renderOperators(root) {
  root.innerHTML = `<div class="toolbar">
      <input id="q" placeholder="Filter by name or ID…" />
      <button class="btn primary" id="btnAdd">+ Add operator</button>
    </div><div id="list"></div>`;
  const host = $("#list", root);
  let all = [];
  try {
    const snap = await getDocs(query(collection(db, "railOperators"), orderBy("name"), limit(PAGE_SIZE)));
    all = snap.docs.map((d) => ({ id: d.id, ...d.data() }));
  } catch (e) { host.innerHTML = errCard(e); return; }
  const paint = () => {
    const q = $("#q", root).value.trim().toLowerCase();
    const rows = all.filter((d) => !q || [d.name, d.id, d.countryIso, d.type].join(" ").toLowerCase().includes(q));
    if (!rows.length) {
      host.innerHTML = emptyState("No operators match",
        all.length ? "Try a different filter." : "The railOperators collection is empty — run the Firestore seeder first.");
      return;
    }
    host.innerHTML = `<div class="card table-wrap"><table><thead><tr>
      <th>ID</th><th>Name</th><th>Type</th><th>Country</th><th></th></tr></thead><tbody>${
      rows.map((d) => `<tr><td><b>${esc(d.id)}</b></td><td>${esc(d.name || "—")}</td>
      <td>${esc(d.type || "—")}</td><td>${esc(d.countryIso || "—")}</td>
      <td><div class="row-actions">
        <button class="btn sm" data-edit="${esc(d.id)}">Edit</button>
        <button class="btn sm danger" data-del="${esc(d.id)}">Delete</button>
      </div></td></tr>`).join("")}</tbody></table></div>
    <p class="muted small">${rows.length} of ${all.length} operators shown (page limit ${PAGE_SIZE}).</p>`;
    host.querySelectorAll("[data-edit]").forEach((b) => b.addEventListener("click", () => editOperator(b.dataset.edit)));
    host.querySelectorAll("[data-del]").forEach((b) => b.addEventListener("click", () => deleteDocFlow("railOperators", b.dataset.del, "operator")));
  };
  $("#q", root).addEventListener("input", paint);
  $("#btnAdd", root).addEventListener("click", () => editOperator(null));
  paint();

  async function editOperator(id) {
    if (!canWriteSection("operators")) return toast("Your role may not edit operators.", true);
    const d = id ? all.find((x) => x.id === id) : {};
    const ok = await openModal(id ? "Edit operator" : "Add operator", formHtml([
      { key: "id", label: "Operator ID (e.g. FI.VR — also the document ID)", value: d.id || "" },
      { key: "name", label: "Name", value: d.name || "" },
      { key: "type", label: "Type (national / regional / private…)", value: d.type || "" },
      { key: "countryIso", label: "Country ISO", value: d.countryIso || "" },
    ]));
    if (!ok) return;
    const v = readForm($("#modalBody"));
    const oid = (v.id || "").trim();
    if (!oid || !v.name) return toast("Operator ID and name are required.", true);
    try {
      await setDoc(doc(db, "railOperators", oid),
        { name: v.name.trim(), type: v.type.trim(), countryIso: v.countryIso.trim().toUpperCase() }, { merge: true });
      toast(id ? "Operator updated." : "Operator added.");
      route();
    } catch (e) { toast("Save failed: " + errText(e), true); }
  }
}

/* ---------- section: data sources ---------- */
/* dataSources docs (read by the Worker syncFeeds — ported from functions/src/index.ts):
   {sourceId, url, kind: "gtfs-rt" | "json", apiKeySecret?, enabled}.
   Rules: read is public; WRITE is SUPER_ADMIN only. DATA_MANAGER sees this
   section read-only. apiKeySecret is only the NAME of a server secret — the
   value itself never lives in Firestore or in this page. */
async function renderDatasources(root) {
  const readOnly = state.role !== "SUPER_ADMIN";
  root.innerHTML = (readOnly
    ? note("<b>Read-only for your role:</b> only a Super Admin may add, edit or delete data sources (Firestore rules).")
    : "") + `<div class="toolbar">
      <button class="btn primary" id="btnAdd" ${readOnly ? "disabled" : ""}>+ Add data source</button>
    </div><div id="list"></div>`;
  const host = $("#list", root);
  const table = await renderPaged({
    q: query(collection(db, "dataSources"), limit(PAGE_SIZE)),
    columns: [
      { key: "sourceId", label: "Source ID", render: (d) => `<b>${esc(d.sourceId || d.id)}</b>` },
      { key: "url", label: "Feed URL", render: (d) => `<span class="muted small">${esc(d.url || "—")}</span>` },
      { key: "kind", label: "Kind" },
      { key: "enabled", label: "Enabled", render: (d) => d.enabled
        ? `<span class="badge b-green">enabled</span>` : `<span class="badge b-grey">disabled</span>` },
      { key: "apiKeySecret", label: "Secret name", render: (d) => esc(d.apiKeySecret || "—") },
    ],
    actions: readOnly ? null : (d) =>
      `<button class="btn sm" data-edit="${esc(d.id)}">Edit</button>
       <button class="btn sm danger" data-del="${esc(d.id)}">Delete</button>`,
    emptyTitle: "No data sources configured",
    emptyBody: "syncFeeds reads dataSources where enabled == true — with zero configured feeds the server pipeline does nothing. Add a source to start live ingestion.",
    onPaint: (h) => {
      h.querySelectorAll("[data-edit]").forEach((b) => b.addEventListener("click", () => editSource(b.dataset.edit)));
      h.querySelectorAll("[data-del]").forEach((b) => b.addEventListener("click", () => deleteDocFlow("dataSources", b.dataset.del, "data source")));
    },
  });
  host.appendChild(table);
  if (!readOnly) {
    $("#btnAdd", root).addEventListener("click", () => editSource(null));
  }
  async function editSource(id) {
    let d = {};
    if (id) {
      const snap = await getDoc(doc(db, "dataSources", id));
      d = snap.exists() ? snap.data() : {};
    }
    const ok = await openModal(id ? "Edit data source" : "Add data source", formHtml([
      { key: "sourceId", label: "Source ID (e.g. fi.digitraffic — also the document ID)", value: d.sourceId || d.id || "" },
      { key: "url", label: "Feed URL", value: d.url || "" },
      { key: "kind", label: "Kind", type: "select", options: ["gtfs-rt", "json"], value: d.kind || "gtfs-rt" },
      { key: "apiKeySecret", label: "Server secret NAME (optional — the value is never entered here)", value: d.apiKeySecret || "" },
      { key: "enabled", label: "Enabled (syncFeeds only reads enabled sources)", type: "checkbox", value: d.enabled !== false },
    ]) + note("The feed key itself lives in Firebase Functions secrets (FEED_KEYS). This form only stores the secret's <b>name</b>."));
    if (!ok) return;
    const v = readForm($("#modalBody"));
    const sid = (v.sourceId || "").trim();
    if (!sid || !v.url) return toast("Source ID and feed URL are required.", true);
    try {
      await setDoc(doc(db, "dataSources", sid), {
        sourceId: sid, url: v.url.trim(), kind: v.kind,
        apiKeySecret: v.apiKeySecret.trim() || null, enabled: !!v.enabled,
      }, { merge: true });
      toast(id ? "Data source updated." : "Data source added.");
      route();
    } catch (e) { toast("Save failed: " + errText(e), true); }
  }
}

/* ---------- section: API health monitor ---------- */
/* sourceHealth docs (written by syncFeeds every 2 min):
   {ok, latencyMs, itemCount, lastSuccess, error} keyed by sourceId.
   Rules: read if signed in, write never (server only). */
async function renderApihealth(root) {
  root.innerHTML = `<div id="list"></div>`;
  const host = $("#list", root);
  let rows = [];
  try {
    // No orderBy: docs that only carry an error have no lastSuccess field,
    // and orderBy would silently drop them. Sort client-side instead.
    const snap = await getDocs(query(collection(db, "sourceHealth"), limit(PAGE_SIZE)));
    rows = snap.docs.map((d) => ({ id: d.id, ...d.data() }));
  } catch (e) { host.innerHTML = errCard(e); return; }
  if (!rows.length) {
    host.innerHTML = emptyState("No health data yet",
      "sourceHealth is empty. syncFeeds writes one document per configured data source every 2 minutes — with zero dataSources configured there is nothing to monitor.");
    return;
  }
  rows.sort((a, b) => (b.lastSuccess?.toMillis?.() || 0) - (a.lastSuccess?.toMillis?.() || 0));
  host.innerHTML = `<div class="card table-wrap"><table><thead><tr>
    <th>Source</th><th>Status</th><th>Latency</th><th>Items</th><th>Last success</th><th>Error</th>
    </tr></thead><tbody>${rows.map((d) => `<tr>
    <td><b>${esc(d.id)}</b></td>
    <td>${d.ok ? `<span class="badge b-green">OK</span>` : `<span class="badge b-red">FAILING</span>`}</td>
    <td>${d.latencyMs != null ? esc(d.latencyMs) + " ms" : "—"}</td>
    <td>${d.itemCount ?? "—"}</td>
    <td>${fmtTime(d.lastSuccess)}${d.lastSuccess ? ` (${fmtAgo(d.lastSuccess)})` : ""}</td>
    <td class="muted small">${esc(d.error || "—")}</td></tr>`).join("")}</tbody></table></div>
  <p class="muted small">Health is written by the server only — this page is read-only by design.</p>`;
}

/* ---------- generic reference-data section ----------
   For collections whose documents have no fixed schema in code yet
   (globalTrains, globalStations, globalTimetables, globalTrips): render the
   id + a JSON dump of fields, with a generic JSON edit modal. This keeps the
   dashboard honest instead of inventing columns. */
function genericTable(docs, keys) {
  return `<div class="card table-wrap"><table><thead><tr>
    <th>Document ID</th>${keys.map((k) => `<th>${esc(k)}</th>`).join("")}<th></th>
    </tr></thead><tbody>${docs.map((d) => `<tr><td><b>${esc(d.id)}</b></td>${
    keys.map((k) => `<td>${esc(fmtCell(d[k]))}</td>`).join("")}
    <td><div class="row-actions">
      <button class="btn sm" data-edit="${esc(d.id)}">Edit</button>
      <button class="btn sm danger" data-del="${esc(d.id)}">Delete</button>
    </div></td></tr>`).join("")}</tbody></table></div>`;
}
function fmtCell(v) {
  if (v == null) return "—";
  if (v.toDate) return fmtTime(v);
  if (Array.isArray(v)) return v.length + " items";
  if (typeof v === "object") return JSON.stringify(v).slice(0, 60);
  return String(v);
}
async function editGenericDoc(collName, id, docs) {
  const d = docs.find((x) => x.id === id) || {};
  const { id: _drop, ...fields } = d;
  const ok = await openModal("Edit document — " + collName + " / " + id,
    `<p class="muted small">Fields as JSON (document ID cannot change).
     Timestamps become strings when edited this way — prefer the typed forms
     in the Countries / Operators / Routes sections where they exist.</p>` +
    formHtml([{ key: "json", label: "Document fields (JSON)", type: "textarea",
      value: JSON.stringify(fields, null, 2) }]));
  if (!ok) return;
  let parsed;
  try { parsed = JSON.parse(readForm($("#modalBody")).json); }
  catch { return toast("Invalid JSON — nothing saved.", true); }
  try {
    await setDoc(doc(db, collName, id), parsed, { merge: true });
    toast("Document updated.");
    route();
  } catch (e) { toast("Save failed: " + errText(e), true); }
}
async function renderGenericSection(root, collName, keys, emptyTitle, emptyBody, addLabel) {
  root.innerHTML = `<div class="toolbar">
      <input id="q" placeholder="Filter by document ID…" />
      <button class="btn primary" id="btnAdd">${esc(addLabel)}</button>
    </div><div id="list"></div>`;
  const host = $("#list", root);
  let all = [];
  try {
    const snap = await getDocs(query(collection(db, collName), limit(PAGE_SIZE)));
    all = snap.docs.map((d) => ({ id: d.id, ...d.data() }));
  } catch (e) { host.innerHTML = errCard(e); return; }
  const paint = () => {
    const q = $("#q", root).value.trim().toLowerCase();
    const rows = all.filter((d) => !q || d.id.toLowerCase().includes(q));
    if (!rows.length) {
      host.innerHTML = emptyState(emptyTitle, all.length ? "Try a different filter." : emptyBody);
      return;
    }
    host.innerHTML = genericTable(rows, keys) +
      `<p class="muted small">${rows.length} of ${all.length} shown (page limit ${PAGE_SIZE}).</p>`;
    host.querySelectorAll("[data-edit]").forEach((b) => b.addEventListener("click", () => {
      if (!canWriteSection(collName)) return toast("Your role may not edit this collection.", true);
      editGenericDoc(collName, b.dataset.edit, all);
    }));
    host.querySelectorAll("[data-del]").forEach((b) => b.addEventListener("click", () => {
      if (!canWriteSection(collName)) return toast("Your role may not delete from this collection.", true);
      deleteDocFlow(collName, b.dataset.del, "document");
    }));
  };
  $("#q", root).addEventListener("input", paint);
  $("#btnAdd", root).addEventListener("click", async () => {
    if (!canWriteSection(collName)) return toast("Your role may not add to this collection.", true);
    const ok = await openModal("Add document — " + collName, formHtml([
      { key: "id", label: "Document ID", value: "" },
      { key: "json", label: "Document fields (JSON)", type: "textarea", value: "{\n  \n}" },
    ]));
    if (!ok) return;
    const v = readForm($("#modalBody"));
    let parsed = {};
    try { parsed = JSON.parse(v.json || "{}"); } catch { return toast("Invalid JSON — nothing saved.", true); }
    if (!v.id.trim()) return toast("Document ID is required.", true);
    try {
      await setDoc(doc(db, collName, v.id.trim()), parsed);
      toast("Document added.");
      route();
    } catch (e) { toast("Save failed: " + errText(e), true); }
  });
  paint();
}

/* ---------- section: trains ---------- */
/* globalTrains: no documents exist yet (audit §18) and no code writes them.
   Expected shape (mirrors the app's TrainPosition): trainId, trainName,
   trainNumber, countryIso, operatorId. Rendered generically until real
   documents define the schema. */
async function renderTrains(root) {
  return renderGenericSection(root, "globalTrains",
    ["trainName", "trainNumber", "countryIso", "operatorId"],
    "No trains registered",
    "globalTrains is empty — no code writes train records yet. Trains currently reach the app only as live positions (Finland, Digitraffic) or schedule-derived routes.",
    "+ Add train");
}

/* ---------- section: stations ---------- */
/* globalStations: no documents exist yet. Expected shape: stationCode, name,
   countryIso, lat, lon. */
async function renderStations(root) {
  return renderGenericSection(root, "globalStations",
    ["name", "stationCode", "countryIso"],
    "No stations registered",
    "globalStations is empty — stations currently exist only inside route stop lists (globalRoutes). Add station records here to build a standalone registry.",
    "+ Add station");
}

/* ---------- section: routes ---------- */
/* globalRoutes docs (seeded, 5 BD routes):
   {trainId, trainName, trainNumber, countryIso, operatorId, timezone,
    stops[{stationCode, name, lat, lon, arrTimeOfDay, depTimeOfDay, dwellSeconds}]} */
async function renderRoutes(root) {
  root.innerHTML = `<div class="toolbar">
      <input id="q" placeholder="Filter by train name, number or country…" />
      <button class="btn primary" id="btnAdd">+ Add route</button>
    </div><div id="list"></div>`;
  const host = $("#list", root);
  let all = [];
  try {
    const snap = await getDocs(query(collection(db, "globalRoutes"), orderBy("trainNumber"), limit(PAGE_SIZE)));
    all = snap.docs.map((d) => ({ id: d.id, ...d.data() }));
  } catch (e) { host.innerHTML = errCard(e); return; }
  const paint = () => {
    const q = $("#q", root).value.trim().toLowerCase();
    const rows = all.filter((d) => !q || [d.trainName, d.trainNumber, d.countryIso, d.trainId]
      .join(" ").toLowerCase().includes(q));
    if (!rows.length) {
      host.innerHTML = emptyState("No routes match",
        all.length ? "Try a different filter." : "globalRoutes is empty — run the Firestore seeder first.");
      return;
    }
    host.innerHTML = `<div class="card table-wrap"><table><thead><tr>
      <th>Train</th><th>Number</th><th>Country</th><th>Operator</th><th>Stops</th><th></th>
      </tr></thead><tbody>${rows.map((d) => `<tr>
      <td><b>${esc(d.trainName || d.trainId || d.id)}</b><br /><span class="muted small">${esc(d.trainId || "")}</span></td>
      <td>${esc(d.trainNumber || "—")}</td><td>${esc(d.countryIso || "—")}</td>
      <td>${esc(d.operatorId || "—")}</td>
      <td>${Array.isArray(d.stops) ? d.stops.length : "—"}</td>
      <td><div class="row-actions">
        <button class="btn sm" data-view="${esc(d.id)}">Stops</button>
        <button class="btn sm" data-edit="${esc(d.id)}">Edit</button>
        <button class="btn sm danger" data-del="${esc(d.id)}">Delete</button>
      </div></td></tr>`).join("")}</tbody></table></div>
    <p class="muted small">${rows.length} of ${all.length} routes shown. Station times and coordinates in seeded routes are estimates, not the official timetable — replace before production use.</p>`;
    host.querySelectorAll("[data-view]").forEach((b) => b.addEventListener("click", () => showStops(b.dataset.view)));
    host.querySelectorAll("[data-edit]").forEach((b) => b.addEventListener("click", () => editRoute(b.dataset.edit)));
    host.querySelectorAll("[data-del]").forEach((b) => b.addEventListener("click", () => deleteDocFlow("globalRoutes", b.dataset.del, "route")));
  };
  $("#q", root).addEventListener("input", paint);
  $("#btnAdd", root).addEventListener("click", () => editRoute(null));
  paint();

  function showStops(id) {
    const d = all.find((x) => x.id === id);
    const stops = Array.isArray(d.stops) ? d.stops : [];
    openModal("Stops — " + (d.trainName || id),
      stops.length
        ? `<table><thead><tr><th>Code</th><th>Station</th><th>Arr</th><th>Dep</th></tr></thead><tbody>${
            stops.map((s) => `<tr><td>${esc(s.stationCode || "")}</td><td>${esc(s.name || "")}</td>
            <td>${esc(s.arrTimeOfDay || "—")}</td><td>${esc(s.depTimeOfDay || "—")}</td></tr>`).join("")}
          </tbody></table>`
        : `<p class="muted">This route has no stops listed.</p>`, "Close");
  }
  async function editRoute(id) {
    if (!canWriteSection("routes")) return toast("Your role may not edit routes.", true);
    const d = id ? all.find((x) => x.id === id) : {};
    const ok = await openModal(id ? "Edit route" : "Add route", formHtml([
      { key: "trainId", label: "Train ID (e.g. BD:701 — also the document ID)", value: d.trainId || d.id || "" },
      { key: "trainName", label: "Train name", value: d.trainName || "" },
      { key: "trainNumber", label: "Train number", value: d.trainNumber || "" },
      { key: "countryIso", label: "Country ISO", value: d.countryIso || "" },
      { key: "operatorId", label: "Operator ID", value: d.operatorId || "" },
      { key: "timezone", label: "Timezone (IANA)", value: d.timezone || "" },
      { key: "stopsJson", label: "Stops (JSON array — code, name, lat, lon, arr/dep times)", type: "textarea",
        value: JSON.stringify(d.stops || [], null, 2) },
    ]));
    if (!ok) return;
    const v = readForm($("#modalBody"));
    let stops = d.stops || [];
    try { stops = JSON.parse(v.stopsJson || "[]"); } catch { return toast("Stops JSON is invalid — nothing saved.", true); }
    const tid = (v.trainId || "").trim();
    if (!tid || !v.trainName) return toast("Train ID and name are required.", true);
    try {
      await setDoc(doc(db, "globalRoutes", tid), {
        trainId: tid, trainName: v.trainName.trim(), trainNumber: v.trainNumber.trim(),
        countryIso: v.countryIso.trim().toUpperCase(), operatorId: v.operatorId.trim(),
        timezone: v.timezone.trim(), stops,
      }, { merge: true });
      toast(id ? "Route updated." : "Route added.");
      route();
    } catch (e) { toast("Save failed: " + errText(e), true); }
  }
}

/* ---------- section: timetables ---------- */
/* globalTimetables: no documents exist yet. File import is OUT OF SCOPE for
   this dashboard — this section lists existing timetable documents and the
   import instructions, and says plainly that upload is not implemented. */
async function renderTimetables(root) {
  root.innerHTML = note("<b>File import is not implemented yet.</b> Uploading a GTFS or JSON " +
    "timetable file from this page is out of scope — there is no server import " +
    "endpoint and no Storage bucket on the free plan. Timetables today are seeded " +
    "from <code>functions/src/data/</code> by the Firestore seeder. This section " +
    "lists the timetable documents that already exist.") + `<div id="list"></div>`;
  const host = $("#list", root);
  const table = await renderPaged({
    q: query(collection(db, "globalTimetables"), limit(PAGE_SIZE)),
    columns: [
      { key: "id", label: "Document ID", render: (d) => `<b>${esc(d.id)}</b>` },
      { key: "trainId", label: "Train" },
      { key: "countryIso", label: "Country" },
      { key: "validFrom", label: "Valid from", render: (d) => fmtTime(d.validFrom) },
      { key: "validTo", label: "Valid to", render: (d) => fmtTime(d.validTo) },
    ],
    actions: (d) =>
      `<button class="btn sm" data-view="${esc(d.id)}">View</button>
       <button class="btn sm danger" data-del="${esc(d.id)}">Delete</button>`,
    emptyTitle: "No timetables stored",
    emptyBody: "globalTimetables is empty. The 5 seeded Bangladesh routes live in globalRoutes, not here.",
    onPaint: (h) => {
      h.querySelectorAll("[data-view]").forEach((b) => b.addEventListener("click", async () => {
        const snap = await getDoc(doc(db, "globalTimetables", b.dataset.view));
        const data = snap.exists() ? snap.data() : {};
        openModal("Timetable — " + b.dataset.view,
          `<pre class="json">${esc(JSON.stringify(data, null, 2))}</pre>`, "Close");
      }));
      h.querySelectorAll("[data-del]").forEach((b) => b.addEventListener("click", () =>
        deleteDocFlow("globalTimetables", b.dataset.del, "timetable")));
    },
  });
  host.appendChild(table);
}

/* ---------- section: GPS reports ---------- */
/* globalGpsReports docs (written by the Worker POST /api/gps-report):
   {uid, trainId, lat, lon, speedMps, accuracyM, trust, status
    ("accepted" | "pending"), createdMs, createdAt}.
   Rules: read/update/delete isAnyAdmin; create is server-Worker-only. */
async function renderGps(root) {
  root.innerHTML = note("Community GPS reports are <b>validated server-side</b> " +
    "(coordinates, accuracy ≤ 100 m, speed ≤ 400 km/h, 20 reports / 5 min per user). " +
    "Reports marked <b>pending</b> have low trust and are not used yet. " +
    "Accepted reports are aggregated into COMMUNITY_LIVE positions by the " +
    "Worker cron (every 2 min). NOTE (build #24): the Worker is built but " +
    "not deployed yet — it needs a Cloudflare deploy token — so no " +
    "aggregation runs until it is live. Accept a report here to mark it accepted.") + `<div id="list"></div>`;
  const host = $("#list", root);
  const table = await renderPaged({
    q: query(collection(db, "globalGpsReports"), orderBy("createdMs", "desc"), limit(PAGE_SIZE)),
    columns: [
      { key: "createdMs", label: "When", render: (d) => d.createdMs ? fmtTime(new Date(d.createdMs)) : "—" },
      { key: "trainId", label: "Train" },
      { key: "uid", label: "User", render: (d) => esc((d.uid || "").slice(0, 12)) },
      { key: "lat", label: "Lat", render: (d) => d.lat != null ? Number(d.lat).toFixed(4) : "—" },
      { key: "lon", label: "Lon", render: (d) => d.lon != null ? Number(d.lon).toFixed(4) : "—" },
      { key: "trust", label: "Trust", render: (d) => d.trust != null ? Number(d.trust).toFixed(2) : "—" },
      { key: "status", label: "Status", render: (d) => statusBadge(d.status) },
    ],
    actions: (d) =>
      `<button class="btn sm" data-accept="${esc(d.id)}">Accept</button>
       <button class="btn sm" data-reject="${esc(d.id)}">Reject</button>
       <button class="btn sm danger" data-del="${esc(d.id)}">Delete</button>`,
    emptyTitle: "No GPS reports yet",
    emptyBody: "No community GPS reports have been submitted. Reports appear here once users share their position from the app.",
    onPaint: (h) => {
      h.querySelectorAll("[data-accept]").forEach((b) => b.addEventListener("click", () => setGpsStatus(b.dataset.accept, "accepted")));
      h.querySelectorAll("[data-reject]").forEach((b) => b.addEventListener("click", () => setGpsStatus(b.dataset.reject, "rejected")));
      h.querySelectorAll("[data-del]").forEach((b) => b.addEventListener("click", () => deleteDocFlow("globalGpsReports", b.dataset.del, "GPS report")));
    },
  });
  host.appendChild(table);
  async function setGpsStatus(id, status) {
    try {
      await updateDoc(doc(db, "globalGpsReports", id), { status });
      toast("Report marked " + status + ".");
      route();
    } catch (e) { toast("Update failed: " + errText(e), true); }
  }
}

/* ---------- section: live tracking monitor ---------- */
/* globalLivePositions docs (written by syncFeeds / Digitraffic):
   {trainId, trainName, trainNumber, countryIso, operatorId, lat, lon,
    speedKph, level, observedAtUtc}. Rules: read if signed in, write never.
   proxyTrains treats positions older than 15 min as gone and older than
   3 min as STALE_DATA — the same cutoffs are shown here. */
async function renderLive(root) {
  root.innerHTML = `<div class="toolbar">
      <select id="levelFilter">
        <option value="">All levels</option>
        <option>OFFICIAL_LIVE</option><option>COMMUNITY_LIVE</option>
        <option>SCHEDULE_ESTIMATED</option><option>STALE_DATA</option>
      </select>
      <button class="btn" id="btnRefresh">Refresh</button>
    </div>
    <p class="muted small">Positions older than 15 minutes are dropped by the server feed; older than 3 minutes count as stale. Read-only — positions come from feeds, never from this page.</p>
    <div id="list"></div>`;
  const host = $("#list", root);
  const load = async () => {
    const level = $("#levelFilter", root).value;
    let rows = [];
    try {
      const snap = await getDocs(query(collection(db, "globalLivePositions"),
        orderBy("observedAtUtc", "desc"), limit(PAGE_SIZE)));
      rows = snap.docs.map((d) => ({ id: d.id, ...d.data() }));
    } catch (e) { host.innerHTML = errCard(e); return; }
    if (level) rows = rows.filter((d) => d.level === level);
    if (!rows.length) {
      host.innerHTML = emptyState("No live positions" + (level ? " at this level" : ""),
        "globalLivePositions is empty right now. Only Finland has a live feed (Digitraffic); other countries appear here only once a data source is configured and syncFeeds runs.");
      return;
    }
    host.innerHTML = `<div class="card table-wrap"><table><thead><tr>
      <th>Train</th><th>Country</th><th>Speed</th><th>Level</th><th>Observed</th>
      </tr></thead><tbody>${rows.map((d) => `<tr>
      <td><b>${esc(d.trainName || d.trainId || d.id)}</b><br /><span class="muted small">${esc(d.trainNumber || "")} · ${esc(d.operatorId || "")}</span></td>
      <td>${esc(d.countryIso || "—")}</td>
      <td>${d.speedKph != null ? esc(d.speedKph) + " km/h" : "—"}</td>
      <td>${levelBadge(d.level)}</td>
      <td>${fmtTime(d.observedAtUtc)} (${fmtAgo(d.observedAtUtc)})</td></tr>`).join("")}
      </tbody></table></div><p class="muted small">${rows.length} positions shown (page limit ${PAGE_SIZE}).</p>`;
  };
  $("#levelFilter", root).addEventListener("change", load);
  $("#btnRefresh", root).addEventListener("click", load);
  await load();
}

/* ---------- section: community moderation ---------- */
/* chatReports docs (rules only — no code writes them yet):
   expected fields: trainId, messageId, reporterUid, reason, status, createdAt.
   Rules: create if signed in; read/update if isAnyAdmin; delete NOT allowed.
   The reported message itself lives at chats/{trainId}/messages/{messageId}
   (rules: update/delete if isAnyAdmin). */
async function renderModeration(root) {
  root.innerHTML = note("Reports come from the app's chat. Today <b>no code writes " +
    "chatReports yet</b> — the Android app has no report button wired to this " +
    "collection — so this list is usually empty. When a report exists, you can " +
    "mark it resolved and delete the offending message.") + `<div id="list"></div>`;
  const host = $("#list", root);
  const table = await renderPaged({
    q: query(collection(db, "chatReports"), limit(PAGE_SIZE)),
    columns: [
      { key: "createdAt", label: "Reported", render: (d) => fmtTime(d.createdAt) },
      { key: "trainId", label: "Train / chat", render: (d) => esc(d.trainId || "—") },
      { key: "reporterUid", label: "Reporter", render: (d) => esc((d.reporterUid || "").slice(0, 12)) },
      { key: "reason", label: "Reason", render: (d) => esc(d.reason || "—") },
      { key: "status", label: "Status", render: (d) => statusBadge(d.status || "open") },
    ],
    actions: (d) =>
      `<button class="btn sm" data-view="${esc(d.id)}">Message</button>
       <button class="btn sm" data-resolve="${esc(d.id)}">Resolve</button>
       <button class="btn sm danger" data-delmsg="${esc(d.id)}">Delete message</button>`,
    emptyTitle: "No chat reports",
    emptyBody: "chatReports is empty. Nothing to moderate right now.",
    onPaint: (h) => {
      h.querySelectorAll("[data-view]").forEach((b) => b.addEventListener("click", () => viewReportMessage(b.dataset.view)));
      h.querySelectorAll("[data-resolve]").forEach((b) => b.addEventListener("click", () => resolveReport(b.dataset.resolve)));
      h.querySelectorAll("[data-delmsg]").forEach((b) => b.addEventListener("click", () => deleteReportedMessage(b.dataset.delmsg)));
    },
  });
  host.appendChild(table);

  async function reportDoc(id) {
    const snap = await getDoc(doc(db, "chatReports", id));
    return snap.exists() ? { id: snap.id, ...snap.data() } : null;
  }
  async function viewReportMessage(id) {
    const r = await reportDoc(id);
    if (!r || !r.trainId || !r.messageId) {
      return openModal("Reported message",
        `<p class="muted">This report does not carry a train/message reference, so the message cannot be opened directly.</p><pre class="json">${esc(JSON.stringify(r || {}, null, 2))}</pre>`, "Close");
    }
    const msg = await getDoc(doc(db, "chats", r.trainId, "messages", r.messageId));
    const m = msg.exists() ? msg.data() : null;
    openModal("Reported message — " + r.trainId,
      m
        ? `<p><b>${esc(m.authorName || m.uid || "Unknown")}</b> <span class="muted small">${fmtTime(m.createdAt)}</span></p>
           <p>${esc(m.text || "")}</p>`
        : `<p class="muted">Message not found — it may already have been deleted.</p>`, "Close");
  }
  async function resolveReport(id) {
    try {
      await updateDoc(doc(db, "chatReports", id), { status: "resolved" });
      toast("Report marked resolved.");
      route();
    } catch (e) { toast("Update failed: " + errText(e), true); }
  }
  async function deleteReportedMessage(id) {
    const r = await reportDoc(id);
    if (!r || !r.trainId || !r.messageId) return toast("No message reference on this report — cannot delete.", true);
    if (!await confirmDlg("Delete message",
      `Delete the reported message in chat ${r.trainId}? The report itself stays (rules do not allow deleting chatReports).`, "Delete message")) return;
    try {
      await deleteDoc(doc(db, "chats", r.trainId, "messages", r.messageId));
      await updateDoc(doc(db, "chatReports", id), { status: "resolved" });
      toast("Message deleted; report marked resolved.");
      route();
    } catch (e) { toast("Delete failed: " + errText(e), true); }
  }
}

/* ---------- section: user management ---------- */
/* IMPORTANT — what this section can and cannot do (Firestore rules):
 * - users/{uid} may be read/updated ONLY by that user themself, so an admin
 *   CANNOT list users from Firestore and there is no list-users callable.
 *   Role changes therefore need the target user's UID, entered below.
 * - The only role change path is the Worker POST /api/admin/set-role
 *   (super-admin only; see the 501 note in the header comment).
 *   It sets the Auth custom claim and writes adminAuditLogs.
 * - The target must sign out and back in before the new role claim appears
 *   in their ID token. */
async function renderUsers(root) {
  if (state.role !== "SUPER_ADMIN") {
    root.innerHTML = emptyState("Super Admin only",
      "Changing roles uses the server-side setUserRole tool, which only a Super Admin may call. Your role cannot manage users.");
    return;
  }
  root.innerHTML = note("<b>No user list exists:</b> Firestore rules let each user read " +
    "only their own <code>users/{uid}</code> document, and there is no " +
    "list-users function — so admins cannot browse users here. Enter the target " +
    "user's UID (from Firebase Console &gt; Authentication, or from a GPS/chat " +
    "record) to change their role. The change takes effect after the user " +
    "signs out and back in.") + `
    <div class="card"><h2>Change a user's role</h2>
      <form id="roleForm">
        <label>User UID <input id="roleUid" required placeholder="Firebase Auth UID" /></label>
        <label>New role <select id="roleNew">
          ${ROLES.map((r) => `<option value="${r}">${ROLE_LABEL[r]} (${r})</option>`).join("")}
        </select></label>
        <p class="muted small">Only the server can grant admin privileges. This form calls
        setUserRole, which verifies you are a Super Admin, sets the Auth custom
        claim, and writes an audit log entry. It can never be used by a client
        to promote itself.</p>
        <button type="submit" class="btn primary">Set role</button>
      </form>
    </div>
    <div id="recentRoles"></div>`;
  $("#roleForm", root).addEventListener("submit", async (e) => {
    e.preventDefault();
    const uid = $("#roleUid", root).value.trim();
    const role = $("#roleNew", root).value;
    if (!uid) return toast("User UID is required.", true);
    if (!await confirmDlg("Set role",
      `Set user ${uid} to ${ROLE_LABEL[role]} (${role})? This writes an adminAuditLogs entry.`, "Set role")) return;
    try {
      const res = await setUserRoleFn({ uid, role });
      if (res.data && res.data.ok) {
        toast(`Role set to ${ROLE_LABEL[role]}. The user must sign out and back in for it to take effect.`);
        route();
      } else {
        toast("Unexpected response from setUserRole.", true);
      }
    } catch (ex) { toast("Role change failed: " + errText(ex), true); }
  });
  // Recent role changes, from the audit log. No where() clause here:
  // where("action","==","setRole") + orderBy("at") would need a composite
  // index that does not exist in firestore.indexes.json, so filter in code.
  const host = $("#recentRoles", root);
  try {
    const snap = await getDocs(query(collection(db, "adminAuditLogs"),
      orderBy("at", "desc"), limit(50)));
    const rows = snap.docs.map((d) => d.data()).filter((x) => x.action === "setRole").slice(0, 10);
    if (!rows.length) {
      host.innerHTML = emptyState("No role changes recorded",
        "adminAuditLogs has no setRole entries yet.");
    } else {
      host.innerHTML = `<div class="card"><h2>Recent role changes</h2><table><thead><tr>
        <th>When</th><th>User</th><th>Role</th><th>By</th></tr></thead><tbody>${
        rows.map((x) => `<tr>
          <td>${fmtTime(x.at)}</td><td>${esc((x.uid || "").slice(0, 16))}</td>
          <td>${esc(ROLE_LABEL[x.role] || x.role || "—")}</td>
          <td>${esc((x.by || "").slice(0, 12))}</td></tr>`).join("")}
        </tbody></table></div>`;
    }
  } catch (e) { host.innerHTML = errCard(e); }
}

/* ---------- section: rewards ---------- */
/* rewards + rewardTransactions: rules allow read if signed in (transactions
   only the owner's own), write NEVER (backend only). The rewards module
   (§15) is not built yet, so both collections are empty. Read-only here. */
async function renderRewards(root) {
  root.innerHTML = note("<b>Read-only:</b> rewards can only be written by the " +
    "backend (Firestore rules deny all client writes), and the rewards module " +
    "itself is not built yet — there is no way to create rewards or grant " +
    "points from this page.") + `<div id="list"></div>`;
  const host = $("#list", root);
  const table = await renderPaged({
    q: query(collection(db, "rewards"), limit(PAGE_SIZE)),
    columns: [
      { key: "id", label: "Reward ID", render: (d) => `<b>${esc(d.id)}</b>` },
      { key: "title", label: "Title", render: (d) => esc(d.title || d.name || "—") },
      { key: "points", label: "Points", render: (d) => esc(d.points ?? d.cost ?? "—") },
      { key: "active", label: "Active", render: (d) => d.active === false
        ? `<span class="badge b-grey">inactive</span>` : `<span class="badge b-green">active</span>` },
    ],
    emptyTitle: "No rewards defined",
    emptyBody: "The rewards collection is empty — the §15 rewards system has not been built yet.",
  });
  host.appendChild(table);
  host.insertAdjacentHTML("beforeend", note("Reward <b>transactions</b> cannot be " +
    "listed here: rules let each user read only their own transactions, so an " +
    "admin query is denied. A backend summary is needed before this section " +
    "can show transaction totals."));
}

/* ---------- section: lost & found moderation ---------- */
/* lostFound docs (written by the app, build #21):
   {type LOST|FOUND, countryIso, countryName, stationName, title, description,
    photoUrl?, status OPEN|CLAIMED|RESOLVED, uid, authorName, createdAt, updatedAt}.
   Reports live at lostFound/{itemId}/reports/{reportId}:
   {reporterUid, reason, createdAt}. Rules: reports readable by any admin;
   listings updatable/deletable by owner or any admin; reports themselves
   can never be updated or deleted. */
async function renderLostfound(root) {
  root.innerHTML = `<div class="toolbar">
      <select id="statusFilter">
        <option value="">All statuses</option>
        <option>OPEN</option><option>CLAIMED</option><option>RESOLVED</option>
      </select>
      <select id="typeFilter">
        <option value="">Lost + found</option>
        <option>LOST</option><option>FOUND</option>
      </select>
    </div>
    <div id="reports"></div><div id="list"></div>`;
  const reportsHost = $("#reports", root);
  // Reports first: an admin's job here is to act on reports.
  try {
    const rsnap = await getDocs(query(collectionGroup(db, "reports"), limit(PAGE_SIZE)));
    const reports = rsnap.docs.map((d) => {
      const itemId = d.ref.parent.parent ? d.ref.parent.parent.id : "?";
      return { id: d.id, itemId, ...d.data() };
    });
    if (reports.length) {
      reportsHost.innerHTML = `<div class="card"><h2>Reports on listings (${reports.length})</h2>
        <table><thead><tr><th>Reported</th><th>Item</th><th>Reporter</th><th>Reason</th></tr></thead><tbody>${
        reports.map((r) => `<tr><td>${fmtTime(r.createdAt)}</td>
          <td><a href="#/lostfound" data-item="${esc(r.itemId)}">${esc(r.itemId.slice(0, 14))}</a></td>
          <td>${esc((r.reporterUid || "").slice(0, 12))}</td>
          <td>${esc(r.reason || "—")}</td></tr>`).join("")}
        </tbody></table>
        <p class="muted small">Reports cannot be edited or deleted (Firestore rules) — act on the listing itself below.</p></div>`;
    }
  } catch (e) {
    reportsHost.innerHTML = errCard(e);
  }
  const host = $("#list", root);
  const load = async () => {
    const status = $("#statusFilter", root).value;
    const type = $("#typeFilter", root).value;
    let rows = [];
    try {
      const snap = await getDocs(query(collection(db, "lostFound"), orderBy("createdAt", "desc"), limit(PAGE_SIZE)));
      rows = snap.docs.map((d) => ({ id: d.id, ...d.data() }));
    } catch (e) { host.innerHTML = errCard(e); return; }
    if (status) rows = rows.filter((d) => d.status === status);
    if (type) rows = rows.filter((d) => d.type === type);
    if (!rows.length) {
      host.innerHTML = emptyState("No lost & found listings",
        "The lostFound collection is empty — no user has reported a lost or found item yet.");
      return;
    }
    host.innerHTML = `<div class="card table-wrap"><table><thead><tr>
      <th>Title</th><th>Type</th><th>Station · Country</th><th>Status</th><th>Reporter</th><th>Created</th><th></th>
      </tr></thead><tbody>${rows.map((d) => `<tr>
      <td><b>${esc(d.title || "—")}</b><br /><span class="muted small">${esc((d.description || "").slice(0, 60))}</span></td>
      <td>${esc(d.type || "—")}</td>
      <td>${esc(d.stationName || "—")} · ${esc(d.countryName || d.countryIso || "—")}</td>
      <td>${statusBadge(d.status)}</td>
      <td>${esc(d.authorName || (d.uid || "").slice(0, 8))}</td>
      <td>${fmtTime(d.createdAt)}</td>
      <td><div class="row-actions">
        <button class="btn sm" data-status="${esc(d.id)}">Set status</button>
        <button class="btn sm danger" data-del="${esc(d.id)}">Delete</button>
      </div></td></tr>`).join("")}</tbody></table></div>
    <p class="muted small">${rows.length} listings shown (page limit ${PAGE_SIZE}). Photo upload is not available in the app yet — photoUrl is empty on all listings until a free photo host is wired.</p>`;
    host.querySelectorAll("[data-status]").forEach((b) => b.addEventListener("click", async () => {
      const ok = await openModal("Set listing status", formHtml([
        { key: "status", label: "Status", type: "select", options: ["OPEN", "CLAIMED", "RESOLVED"], value: "OPEN" },
      ]));
      if (!ok) return;
      try {
        await updateDoc(doc(db, "lostFound", b.dataset.status),
          { status: readForm($("#modalBody")).status, updatedAt: Timestamp.now() });
        toast("Status updated.");
        load();
      } catch (e) { toast("Update failed: " + errText(e), true); }
    }));
    host.querySelectorAll("[data-del]").forEach((b) => b.addEventListener("click", () => deleteDocFlow("lostFound", b.dataset.del, "listing")));
  };
  $("#statusFilter", root).addEventListener("change", load);
  $("#typeFilter", root).addEventListener("change", load);
  await load();
}

/* ---------- section: translations ---------- */
/* translations docs: read is public; create if signed in; update if any admin.
   No code writes them yet — the schema is open (one document per string key,
   with one field per language). Edited generically as JSON. */
async function renderTranslations(root) {
  root.innerHTML = note("Translations are stored one document per string key, " +
    "with one field per language code (e.g. <code>en</code>, <code>bn</code>). " +
    "The app today ships only English + Bengali strings in the APK — these " +
    "Firestore documents are the future source for the 38-language framework.") +
    `<div class="toolbar">
      <input id="q" placeholder="Filter by key…" />
      <button class="btn primary" id="btnAdd">+ Add string</button>
    </div><div id="list"></div>`;
  const host = $("#list", root);
  let all = [];
  try {
    const snap = await getDocs(query(collection(db, "translations"), limit(PAGE_SIZE)));
    all = snap.docs.map((d) => ({ id: d.id, ...d.data() }));
  } catch (e) { host.innerHTML = errCard(e); return; }
  const paint = () => {
    const q = $("#q", root).value.trim().toLowerCase();
    const rows = all.filter((d) => !q || d.id.toLowerCase().includes(q));
    if (!rows.length) {
      host.innerHTML = emptyState("No translations stored",
        all.length ? "Try a different filter." : "The translations collection is empty — nothing has been imported yet.");
      return;
    }
    host.innerHTML = `<div class="card table-wrap"><table><thead><tr>
      <th>Key</th><th>English</th><th>Bengali</th><th>Other languages</th><th></th>
      </tr></thead><tbody>${rows.map((d) => {
        const { id, en, bn, ...rest } = d;
        const others = Object.keys(rest);
        return `<tr><td><b>${esc(id)}</b></td><td>${esc(en || "—")}</td><td>${esc(bn || "—")}</td>
        <td>${others.length ? others.map((k) => `<span class="chip">${esc(k)}</span>`).join(" ") : "—"}</td>
        <td><div class="row-actions">
          <button class="btn sm" data-edit="${esc(id)}">Edit</button>
          <button class="btn sm danger" data-del="${esc(id)}">Delete</button>
        </div></td></tr>`; }).join("")}</tbody></table></div>
    <p class="muted small">${rows.length} of ${all.length} strings shown (page limit ${PAGE_SIZE}).</p>`;
    host.querySelectorAll("[data-edit]").forEach((b) => b.addEventListener("click", () => editTranslation(b.dataset.edit)));
    host.querySelectorAll("[data-del]").forEach((b) => b.addEventListener("click", () => deleteDocFlow("translations", b.dataset.del, "translation")));
  };
  $("#q", root).addEventListener("input", paint);
  $("#btnAdd", root).addEventListener("click", () => editTranslation(null));
  paint();

  async function editTranslation(id) {
    if (!canWriteSection("translations")) return toast("Your role may not edit translations.", true);
    const d = id ? all.find((x) => x.id === id) : {};
    const { id: _drop, ...fields } = d;
    const ok = await openModal(id ? "Edit translation — " + id : "Add translation", formHtml([
      { key: "key", label: "String key (document ID)", value: d.id || "" },
      { key: "json", label: "Languages (JSON — one field per language code)", type: "textarea",
        value: JSON.stringify(fields, null, 2) },
    ]));
    if (!ok) return;
    const v = readForm($("#modalBody"));
    let parsed;
    try { parsed = JSON.parse(v.json || "{}"); } catch { return toast("Invalid JSON — nothing saved.", true); }
    if (!v.key.trim()) return toast("String key is required.", true);
    try {
      await setDoc(doc(db, "translations", v.key.trim()), parsed, { merge: true });
      toast(id ? "Translation updated." : "Translation added.");
      route();
    } catch (e) { toast("Save failed: " + errText(e), true); }
  }
}

/* ---------- section: analytics ---------- */
/* Simple client-side breakdowns from the latest 50 documents per collection.
   Labelled as samples, not full aggregates — there is no analytics backend. */
async function renderAnalytics(root) {
  root.innerHTML = `<div class="grid" id="anStats"></div><div id="anBody"></div>`;
  const stats = $("#anStats", root);
  const body = $("#anBody", root);
  body.innerHTML = note("These figures are computed in your browser from the <b>latest " +
    "50 documents</b> of each collection — not full aggregates. There is no " +
    "analytics backend; for exact totals use the Usage section's document counts.");
  try {
    const [live, gps, lf, routes] = await Promise.all([
      getDocs(query(collection(db, "globalLivePositions"), orderBy("observedAtUtc", "desc"), limit(PAGE_SIZE))),
      getDocs(query(collection(db, "globalGpsReports"), orderBy("createdMs", "desc"), limit(PAGE_SIZE))),
      getDocs(query(collection(db, "lostFound"), orderBy("createdAt", "desc"), limit(PAGE_SIZE))),
      getDocs(query(collection(db, "globalRoutes"), limit(PAGE_SIZE))),
    ]);
    const byLevel = {};
    live.docs.forEach((d) => { const l = d.data().level || "UNKNOWN"; byLevel[l] = (byLevel[l] || 0) + 1; });
    const byGps = {};
    gps.docs.forEach((d) => { const s = d.data().status || "unknown"; byGps[s] = (byGps[s] || 0) + 1; });
    const byLf = {};
    lf.docs.forEach((d) => { const s = d.data().status || "unknown"; byLf[s] = (byLf[s] || 0) + 1; });
    const byCountry = {};
    routes.docs.forEach((d) => { const c = d.data().countryIso || "?"; byCountry[c] = (byCountry[c] || 0) + 1; });
    const breakdown = (title, map, badgeFn) => `<div class="card"><h2>${esc(title)}</h2>${
      Object.keys(map).length
        ? `<table><tbody>${Object.entries(map).map(([k, v]) =>
            `<tr><td>${badgeFn ? badgeFn(k) : esc(k)}</td><td><b>${v}</b></td></tr>`).join("")}</tbody></table>`
        : `<div class="empty">No data in the latest ${PAGE_SIZE} documents.</div>`}</div>`;
    stats.innerHTML = [
      ["Live positions (sample)", live.size, ""],
      ["GPS reports (sample)", gps.size, ""],
      ["Lost & found (sample)", lf.size, ""],
      ["Routes", routes.size, ""],
    ].map(([l, v, w]) => `<div class="stat ${w}"><div class="n">${v}</div><div class="l">${esc(l)}</div></div>`).join("");
    body.innerHTML += breakdown("Live positions by tracking level", byLevel, levelBadge)
      + breakdown("GPS reports by status", byGps, statusBadge)
      + breakdown("Lost & found by status", byLf, statusBadge)
      + breakdown("Routes by country", byCountry, null);
  } catch (e) { body.innerHTML = errCard(e); }
}

/* ---------- section: security audit ---------- */
/* adminAuditLogs: read if any admin, write never (server only).
   Entries: {action, uid, role, by, at} — written by setUserRole. */
async function renderSecurity(root) {
  root.innerHTML = note("Audit entries are written by the <b>server only</b> " +
    "(setUserRole). This page is read-only — nothing here can be edited or deleted.") +
    `<div id="list"></div>`;
  const host = $("#list", root);
  const table = await renderPaged({
    q: query(collection(db, "adminAuditLogs"), orderBy("at", "desc"), limit(PAGE_SIZE)),
    columns: [
      { key: "at", label: "When", render: (d) => fmtTime(d.at) },
      { key: "action", label: "Action" },
      { key: "uid", label: "Target", render: (d) => esc((d.uid || "").slice(0, 16)) },
      { key: "role", label: "Role", render: (d) => esc(ROLE_LABEL[d.role] || d.role || "—") },
      { key: "by", label: "By", render: (d) => esc((d.by || "").slice(0, 12)) },
    ],
    emptyTitle: "No audit entries yet",
    emptyBody: "adminAuditLogs is empty. Role changes made through User management will appear here.",
  });
  host.appendChild(table);
}

/* ---------- section: system logs ---------- */
/* There is no systemLogs collection and no logging pipeline wired anywhere
   in the app or functions. Rules also have no match for it, so a read is
   denied — both paths land on the same honest message. */
async function renderLogs(root) {
  try {
    const snap = await getDocs(query(collection(db, "systemLogs"), orderBy("createdAt", "desc"), limit(PAGE_SIZE)));
    if (snap.empty) throw new Error("empty");
    root.innerHTML = `<div class="card table-wrap"><table><thead><tr>
      <th>When</th><th>Level</th><th>Message</th></tr></thead><tbody>${
      snap.docs.map((d) => { const x = d.data(); return `<tr>
        <td>${fmtTime(x.createdAt)}</td><td>${esc(x.level || "info")}</td><td>${esc(x.message || JSON.stringify(x))}</td></tr>`; }).join("")}
      </tbody></table></div>`;
  } catch {
    root.innerHTML = emptyState("System logging is not wired yet",
      "No systemLogs collection exists and no code writes logs to Firestore. Use Firebase Console > Functions > Logs for Cloud Functions logs, and Crashlytics (not installed) would be needed for app crash logs.");
  }
}

/* ---------- section: usage and cost monitoring ---------- */
/* There is NO free client-side Firebase cost/billing API. This section shows
   only measurable facts — document counts, last sync times, and the index
   list from firestore.indexes.json — and says plainly that billing figures
   live in the Firebase Console (Usage and billing). */
async function renderUsage(root) {
  root.innerHTML = note("<b>No billing figures here:</b> Firebase has no " +
    "client-side cost API. Spend, quota and billing alerts live in the " +
    "Firebase Console &gt; Usage and billing (Spark plan — free tier). " +
    "What this page CAN show is document counts, last sync times, and the " +
    "deployed index list.") + `<div id="usageBody"></div>`;
  const body = $("#usageBody", root);
  const colls = ["countries", "railOperators", "dataSources", "sourceHealth",
    "globalTrains", "globalStations", "globalRoutes", "globalTimetables",
    "globalTrips", "globalLivePositions", "globalGpsReports", "chats",
    "lostFound", "rewards", "adminAuditLogs", "systemSettings", "translations"];
  const counts = await Promise.all(colls.map((c) => safeCount(c)));
  body.innerHTML = `<div class="card"><h2>Document counts</h2>
    <div class="grid">${colls.map((c, i) =>
      `<div class="stat"><div class="n">${esc(counts[i])}</div><div class="l">${esc(c)}</div></div>`).join("")}</div>
    <p class="muted small">“—” means your role may not read that collection (rules), not zero.
    Counts come from Firestore aggregate queries and respect the same rules.</p></div>
    <div class="card"><h2>Last feed sync</h2><div id="syncInfo">Loading…</div></div>
    <div class="card"><h2>Composite indexes (from firestore.indexes.json)</h2>
      <table><thead><tr><th>Collection</th><th>Fields</th></tr></thead><tbody>
      <tr><td>globalLivePositions</td><td>countryIso ↑, observedAtUtc ↓</td></tr>
      <tr><td>globalLivePositions</td><td>level ↑, observedAtUtc ↓</td></tr>
      <tr><td>globalTrains</td><td>countryIso ↑, trainNameLower ↑</td></tr>
      <tr><td>globalGpsReports</td><td>uid ↑, createdMs ↓</td></tr>
      </tbody></table>
      <p class="muted small">Note: the messages index (uid ↑, createdAt ↓, collection group) is live in the project but <b>not</b> in firestore.indexes.json — it was created via API. Verify index state in Firebase Console &gt; Firestore &gt; Indexes.</p></div>
    <div class="card"><h2>System settings</h2><div id="settingsBox">Loading…</div></div>`;
  // Last sync from sourceHealth.
  try {
    const snap = await getDocs(query(collection(db, "sourceHealth"), limit(PAGE_SIZE)));
    const rows = snap.docs.map((d) => d.data());
    const latest = rows
      .map((r) => r.lastSuccess?.toMillis?.() || 0)
      .filter(Boolean)
      .sort((a, b) => b - a)[0];
    $("#syncInfo", body).innerHTML = rows.length
      ? `<p>${rows.length} source(s) reporting. Latest successful sync: <b>${latest ? fmtTime(new Date(latest)) + " (" + fmtAgo(new Date(latest)) + ")" : "never"}</b>.</p>`
      : `<p class="muted">No sources reporting — no dataSources are configured.</p>`;
  } catch (e) {
    $("#syncInfo", body).innerHTML = `<p class="muted">Could not read sourceHealth: ${esc(errText(e))}</p>`;
  }
  // systemSettings: read if signed in, write if super admin.
  const box = $("#settingsBox", body);
  try {
    const snap = await getDocs(query(collection(db, "systemSettings"), limit(PAGE_SIZE)));
    const docs = snap.docs.map((d) => ({ id: d.id, ...d.data() }));
    if (!docs.length) {
      box.innerHTML = `<p class="muted">No system settings stored yet.</p>` +
        (state.role === "SUPER_ADMIN"
          ? `<button class="btn primary" id="btnAddSetting">+ Add setting</button>` : "");
    } else {
      box.innerHTML = `<table><thead><tr><th>Key</th><th>Value</th><th></th></tr></thead><tbody>${
        docs.map((d) => { const { id, ...rest } = d; return `<tr><td><b>${esc(id)}</b></td>
          <td class="muted small">${esc(JSON.stringify(rest).slice(0, 120))}</td>
          <td>${state.role === "SUPER_ADMIN" ? `<button class="btn sm" data-edit-setting="${esc(id)}">Edit</button>` : ""}</td></tr>`; }).join("")}
        </tbody></table>` +
        (state.role === "SUPER_ADMIN" ? `<p style="margin-top:12px"><button class="btn primary" id="btnAddSetting">+ Add setting</button></p>` : "");
    }
    if (state.role === "SUPER_ADMIN") {
      const addBtn = $("#btnAddSetting", box);
      if (addBtn) addBtn.addEventListener("click", () => editSetting(null, docs));
      box.querySelectorAll("[data-edit-setting]").forEach((b) =>
        b.addEventListener("click", () => editSetting(b.dataset.editSetting, docs)));
    }
  } catch (e) {
    box.innerHTML = `<p class="muted">Could not read systemSettings: ${esc(errText(e))}</p>`;
  }
  async function editSetting(id, docs) {
    const d = id ? docs.find((x) => x.id === id) : {};
    const { id: _drop, ...fields } = d || {};
    const ok = await openModal(id ? "Edit setting — " + id : "Add setting", formHtml([
      { key: "key", label: "Setting key (document ID)", value: d.id || "" },
      { key: "json", label: "Value (JSON)", type: "textarea", value: JSON.stringify(fields, null, 2) },
    ]));
    if (!ok) return;
    const v = readForm($("#modalBody"));
    let parsed;
    try { parsed = JSON.parse(v.json || "{}"); } catch { return toast("Invalid JSON — nothing saved.", true); }
    if (!v.key.trim()) return toast("Setting key is required.", true);
    try {
      await setDoc(doc(db, "systemSettings", v.key.trim()), parsed, { merge: true });
      toast("Setting saved.");
      route();
    } catch (e) { toast("Save failed: " + errText(e), true); }
  }
}

/* ---------- section registry + boot ---------- */
const SECTION_RENDER = {
  overview: renderOverview,
  countries: renderCountries,
  operators: renderOperators,
  datasources: renderDatasources,
  apihealth: renderApihealth,
  trains: renderTrains,
  stations: renderStations,
  routes: renderRoutes,
  timetables: renderTimetables,
  gps: renderGps,
  live: renderLive,
  moderation: renderModeration,
  users: renderUsers,
  rewards: renderRewards,
  lostfound: renderLostfound,
  translations: renderTranslations,
  analytics: renderAnalytics,
  security: renderSecurity,
  logs: renderLogs,
  usage: renderUsage,
};
