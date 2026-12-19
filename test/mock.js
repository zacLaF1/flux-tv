// Faux serveur Xtream pour tester Flux
const http = require('http'), fs = require('fs'), path = require('path');
// une erreur sur une connexion (client parti, etc.) ne doit jamais arrêter le faux serveur
process.on('uncaughtException', (e) => console.error('erreur ignorée :', e && e.message));
const D = __dirname;
const cats = [{ category_id: '1', category_name: 'Québec' }, { category_id: '2', category_name: 'Sports' }, { category_id: '3', category_name: 'Nouvelles' }];
const live = [];
const names = ['Super Ecran FHD', 'Super Ecran HD', 'Super Ecran SD', 'TVA Test', 'Radio-Canada Test', 'Noovo Test', 'RDS Test', 'TSN Test', 'LCN Test', 'RDI Test', 'Télé-Québec Test', 'Sportsnet Test', 'CNN Test'];
names.forEach((n, i) => live.push({ num: i + 1, name: n, stream_id: i + 1, stream_icon: '', epg_channel_id: 'ch' + (i + 1), category_id: String(i < 3 || i === 7 ? 1 : i < 5 || i === 8 ? 2 : 3), tv_archive: i % 2 ? 1 : 0, tv_archive_duration: 3 }));
// grosse liste comme un vrai fournisseur (25 000 chaînes, 60 catégories, versions SD/HD/FHD/4K)
// pour attraper les gels qu'une petite liste ne montre pas
const extra = ['Sports', 'Cinéma', 'Nouvelles', 'Enfants', 'Musique', 'Documentaires'];
for (let k = 4; k <= 60; k++) cats.push({ category_id: String(k), category_name: (k % 2 ? 'CA| ' : 'FR| ') + extra[k % extra.length] + ' ' + k });
const tags = ['FHD', 'HD', 'SD', '4K', 'ᴴᴰ', ''];
for (let i = names.length + 1; i <= 25000; i++) live.push({ num: i, name: (i % 3 ? 'CA| ' : 'US| ') + 'Chaîne ' + Math.floor(i / 4) + ' ' + tags[i % tags.length], stream_id: i, stream_icon: '', epg_channel_id: 'ch' + i, category_id: String(i <= 400 ? 1 + i % 3 : 1 + i % 60) });
const vod = Array.from({ length: 60 }, (_, i) => ({ stream_id: 1000 + i, name: 'Film test ' + (i + 1), stream_icon: '', rating: (5 + i % 5).toString(), added: String(1700000000 + i * 1000), category_id: String(1 + i % 2), container_extension: 'mp4' }));
const series = Array.from({ length: 20 }, (_, i) => ({ series_id: 2000 + i, name: 'Série test ' + (i + 1), cover: '', rating: '7.5', plot: 'Une série de test.', category_id: '1', last_modified: String(1700000000 + i) }));
function xmltv() {
  const pad = (n) => String(n).padStart(2, '0');
  const fmt = (t) => { const d = new Date(t); return `${d.getUTCFullYear()}${pad(d.getUTCMonth() + 1)}${pad(d.getUTCDate())}${pad(d.getUTCHours())}${pad(d.getUTCMinutes())}00 +0000`; };
  let x = '<?xml version="1.0"?><tv>';
  const titles = ['Le Téléjournal', 'Match de hockey', 'Occupation Double', 'Les nouvelles de 18 h', 'Film de la semaine', 'Salut Bonjour', 'La Poule aux œufs d’or', 'Documentaire nature'];
  const start = Math.floor(Date.now() / 1800e3) * 1800e3 - 6 * 3600e3;
  for (let c = 1; c <= 60; c++) {
    x += `<channel id="ch${c}"><display-name>${c <= names.length ? names[c - 1] : 'Chaîne ' + c}</display-name></channel>`;
    let t = start;
    let k = c;
    while (t < start + 40 * 3600e3) { const dur = [30, 60, 90, 120][k % 4] * 60000; x += `<programme start="${fmt(t)}" stop="${fmt(t + dur)}" channel="ch${c}"><title>${titles[k % titles.length]}</title><desc>Description de l'émission &amp; résumé ${k}.</desc></programme>`; t += dur; k++; }
  }
  return x + '</tv>';
}
// KBPS > 0 : simule une connexion lente (débit maximum en kilobits/s pour chaque flux)
let DELAY = 0, DOWN = false, KBPS = 0;
http.createServer((req, res) => {
  req.on('error', () => {}); res.on('error', () => {});
  const u = new URL(req.url, 'http://x');
  if (u.pathname === '/__ctl') { DELAY = +u.searchParams.get('delay') || 0; DOWN = u.searchParams.get('down') === '1'; KBPS = +u.searchParams.get('kbps') || 0; return res.end('ok'); }
  if (DOWN) { req.socket.destroy(); return; }
  setTimeout(() => handle(req, res, u), DELAY);
}).listen(8899, () => console.log('mock on 8899'));
function handle(req, res, u) {
  const j = (o) => { res.setHeader('Content-Type', 'application/json'); res.end(JSON.stringify(o)); };
  if (u.pathname === '/player_api.php') {
    const a = u.searchParams.get('action');
    if (!a) return j({ user_info: { auth: 1, status: 'Active', exp_date: String(Math.floor(Date.now() / 1000) + 90 * 864e2), max_connections: '1', active_cons: '1' }, server_info: {} });
    if (a === 'get_live_categories' || a === 'get_vod_categories' || a === 'get_series_categories') return j(cats);
    if (a === 'get_live_streams') return j(live);
    if (a === 'get_vod_streams') return j(vod);
    if (a === 'get_series') return j(series);
    if (a === 'get_vod_info') return j({ info: { plot: 'Un film de test pour Flux.', genre: 'Action', releasedate: '2024', duration: '01:45:00', cast: 'Personne' } });
    if (a === 'get_series_info') return j({ info: { plot: 'Série test.', genre: 'Drame' }, episodes: { 1: [1, 2, 3, 4].map(e => ({ id: 3000 + e, episode_num: e, title: 'Épisode ' + e, container_extension: 'mp4', info: { plot: 'Résumé épisode ' + e, duration: '00:42:00' } })), 2: [1, 2].map(e => ({ id: 3100 + e, episode_num: e, title: 'Épisode ' + e, container_extension: 'mp4', info: {} })) } });
  }
  if (u.pathname === '/xmltv.php') { res.setHeader('Content-Type', 'application/xml'); return res.end(xmltv()); }
  const m = u.pathname.match(/^\/(live|timeshift)\/.*?(\d+)\.(ts|m3u8)$/);
  if (m) { const f = path.join(D, 'ch' + (1 + (+m[2] % 3)) + '.ts'); res.setHeader('Content-Type', 'video/mp2t');
    // débit temps réel (~3 Mb/s) avec une avance de 3 s, en boucle, comme un vrai direct
    const buf = fs.readFileSync(f); let pos = 0; let last = Date.now(); let allowed = buf.length / 60 * 3;
    // débit permis : temps réel du fichier, ou moins si la connexion lente est simulée
    const iv = setInterval(() => { const now = Date.now(); const rate = KBPS > 0 ? Math.min(buf.length / 60, KBPS * 125) : buf.length / 60; allowed += (now - last) / 1000 * rate; last = now; const target = allowed; while (pos < target) { const n = Math.min(188 * 700, target - pos); const off = pos % buf.length; const chunk = buf.subarray(off, Math.min(buf.length, off + n)); pos += chunk.length; if (!res.write(chunk)) break; } }, 200);
    req.on('close', () => clearInterval(iv)); res.on('close', () => clearInterval(iv)); return; }
  if (/^\/(movie|series)\//.test(u.pathname)) { const f = path.join(D, 'movie.mp4'); const st = fs.statSync(f); res.setHeader('Content-Type', 'video/mp4'); res.setHeader('Accept-Ranges', 'bytes');
    const r = req.headers.range; if (r) { const [s, e] = r.replace('bytes=', '').split('-').map(Number); const end = e || st.size - 1; res.writeHead(206, { 'Content-Range': `bytes ${s}-${end}/${st.size}`, 'Content-Length': end - s + 1 }); return fs.createReadStream(f, { start: s, end }).pipe(res); }
    res.setHeader('Content-Length', st.size); return fs.createReadStream(f).pipe(res); }
  res.statusCode = 404; res.end();
}
