// Uji Node untuk bagian murni Arena (di antara <<PV-JSON-BEGIN>> dan <<PV-JSON-END>> pada player function).
// Jalankan: node --experimental-strip-types tests/pv_arena_node_test.mjs <path-ke-player-function.ts>
import { createHash, randomBytes } from "node:crypto";
import { readFileSync, writeFileSync } from "node:fs";
import assert from "node:assert/strict";

const file = process.argv[2];
const src = readFileSync(file, "utf8");
const i = src.indexOf("// <<PV-JSON-BEGIN>>"), j = src.indexOf("// <<PV-JSON-END>>");
assert(i > 0 && j > i, "penanda tidak ditemukan");
const tmp = "/tmp/pv_pure_test.ts";
writeFileSync(tmp, src.slice(i, j) + "\nexport { pvInt, pvMd5, pvB64Encode, pvB64Decode, pvParseMultipart, pvForm, pvPickTeam, pvOpponentsJson, pvStartPayload, pvTopJson, pvFindJson };\n");
const m = await import(tmp);

// MD5 sama dengan crypto Node untuk berbagai panjang (batas blok 55/56/63/64/65, kosong, biner, besar)
for (const n of [0, 1, 3, 55, 56, 57, 63, 64, 65, 119, 120, 128, 1000, 4096, 65537]) {
  const buf = randomBytes(n);
  assert.equal(m.pvMd5(new Uint8Array(buf)), createHash("md5").update(buf).digest("hex"), "md5 panjang " + n);
}
assert.equal(m.pvMd5(new TextEncoder().encode("abc")), "900150983cd24fb0d6963f7d28e17f72");

// base64 bolak-balik (termasuk > 0x8000 byte)
for (const n of [0, 1, 2, 3, 100, 40000, 70000]) {
  const buf = new Uint8Array(randomBytes(n));
  assert.deepEqual(Array.from(m.pvB64Decode(m.pvB64Encode(buf))), Array.from(buf));
}

// multipart bergaya libcurl: kolom teks + bagian berkas biner (berisi CRLF, byte tinggi, dan NUL)
function multipart(boundary, fields, file) {
  const chunks = [];
  const enc = (s) => Buffer.from(s, "latin1");
  for (const [k, v] of Object.entries(fields)) chunks.push(enc(`--${boundary}\r\nContent-Disposition: form-data; name="${k}"\r\n\r\n${v}\r\n`));
  chunks.push(enc(`--${boundary}\r\nContent-Disposition: form-data; name="team"; filename="t.bin"\r\nContent-Type: application/octet-stream\r\n\r\n`));
  chunks.push(file); chunks.push(enc(`\r\n--${boundary}--\r\n`));
  return new Uint8Array(Buffer.concat(chunks));
}
const team = Buffer.concat([Buffer.from([0, 255, 13, 10, 13, 10, 128, 45, 45]), randomBytes(300), Buffer.from("\r\n--zzz")]);
const md5 = createHash("md5").update(team).digest("hex");
const body = multipart("----KicBoundary123", { uid: "7", md5, upload: "1", passLevel: "12" }, team);
const parts = m.pvParseMultipart("multipart/form-data; boundary=----KicBoundary123", body);
assert.equal(parts.length, 5);
const form = m.pvForm(parts, { uid: "9", body_b64: "x", content_type: "y", awardts: 5 });
assert.equal(form.uid, "7"); assert.equal(form.passLevel, "12"); assert.equal(form.awardts, "5"); assert.equal(form.body_b64, undefined);
const picked = m.pvPickTeam(parts, md5);
assert.deepEqual(Array.from(picked), Array.from(team));
// md5 salah -> cadangan: bagian berkas terbesar
assert.deepEqual(Array.from(m.pvPickTeam(parts, "00".repeat(16))), Array.from(team));
// batas dengan tanda kutip & LF saja
const lf = new TextEncoder().encode('--B\nContent-Disposition: form-data; name="a"\n\nhalo\n--B--\n');
assert.equal(m.pvForm(m.pvParseMultipart('multipart/form-data; boundary="B"', lf), {}).a, "halo");
assert.deepEqual(m.pvParseMultipart("text/plain", body), []);

// get_opponent_info_2: kunci wajib + 3 lawan; kurang dari 3 = galat (bukan crash di game)
const ov = { opponents: [1, 2, 3].map((n) => ({ kind: "bot", uid: 1100000000 + n, name: "Bot" + n, img: 1, honor: 1000 + n, rank: n })),
  honor: 1010, rank: 4, count: 3, win: 2, ts: 1796000000, time: 3600, daily_total: 10, daily_remain: 7, ticket: 0, require_version: 0, battle_count: 3, score: 2 };
const o = m.pvOpponentsJson(ov, 77);
for (const k of ["size", "myinfo", "ts", "battle_count", "score", "time", "daily_total_count", "daily_remain_count", "ticket", "chanceToBuyTickets", "require_version", "ctime", "award", "info0", "info1", "info2"]) assert(k in o, k);
for (const k of ["honor", "rank", "count", "win"]) assert(Number.isInteger(o.myinfo[k]), "myinfo." + k);
for (const k of ["ts", "rank", "type", "count"]) assert(Number.isInteger(o.award[k]), "award." + k);
for (let n = 0; n < 3; n++) { const x = o["info" + n]; assert(Number.isInteger(x.honor) && Number.isInteger(x.rank) && Number.isInteger(x.uid) && Number.isInteger(x.img) && typeof x.name === "string"); }
assert.equal(o.award.ts, 77); assert.equal(o.size, 3); assert.equal(o.status, 0);
assert.throws(() => m.pvOpponentsJson({ ...ov, opponents: ov.opponents.slice(0, 2) }, 0), /kurang dari 3/);
assert(o.ts < 2147483647 && o.ctime < 2147483647);

// start_pvp_battle: md5 JSON = md5 buffer yang dikirim; status 1 / galat tanpa buffer
const b64 = m.pvB64Encode(new Uint8Array(team));
const s0 = m.pvStartPayload({ status: 0, team_b64: b64, verify_id: "a".repeat(32), opp_rank: 5, opp_honor: 1100, battle_seconds: 180 });
assert.equal(s0.framed, true); assert.equal(s0.json.md5, md5); assert.equal(s0.json.status, 0);
assert.equal(s0.buffer_b64, b64); assert.equal(s0.json.verifyid.length, 32);
for (const k of ["btime", "rank", "honor", "bofct", "bamfct", "bl_factor", "skopfct", "verifyid", "md5"]) assert(k in s0.json, k);
assert.equal(typeof s0.json.bofct, "string");
assert.deepEqual(m.pvStartPayload({ status: 1, time: 321 }), { json: { status: 1, time: 321 }, framed: true });
assert.equal(m.pvStartPayload({ status: -1 }).json.status, -1);
assert.equal(m.pvStartPayload({ status: 0, team_b64: "" }).json.status, -1);

// peringkat / cari
const t = m.pvTopJson([{ uid: 3, honor: 1500, win: 9, img: 1, name: "A" }, { uid: 4, honor: 1400, win: 8, img: 2, name: "B" }]);
assert.equal(t.count, 2); assert.equal(t.r1.name, "B"); assert.equal(m.pvTopJson(null).count, 0);
assert.deepEqual(m.pvFindJson({ found: false }), { status: 1 });
assert.deepEqual(m.pvFindJson({ found: true, uid: 5, name: "Z", img: 3 }), { status: 0, uid: 5, name: "Z", image: 3 });
console.log("OK: uji Node Arena lulus");
