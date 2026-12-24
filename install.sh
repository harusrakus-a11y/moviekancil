#!/usr/bin/env bash
# MovieKancil - server installer (Ubuntu/Debian)
set -euo pipefail
[ "$(id -u)" = 0 ] || { echo "Kena run sebagai root"; exit 1; }
D=/opt/moviekancil
PORT=8090
if ! systemctl is-active --quiet moviekancil && ss -ltn | grep -q ":$PORT "; then
  echo "Port $PORT dah diguna. Install dibatalkan."; exit 1
fi
apt-get update -qq
apt-get install -y -qq python3 python3-venv >/dev/null
mkdir -p $D
id mkancil >/dev/null 2>&1 || useradd -r -s /usr/sbin/nologin mkancil
if [ ! -f $D/env ]; then
  read -rp  "api_id: " API_ID </dev/tty
  read -rsp "api_hash: " API_HASH </dev/tty; echo
  read -rsp "Token bot: " BOT_TOKEN </dev/tty; echo
  read -rsp "Buat password developer: " ADMIN_PASS </dev/tty; echo
  ( umask 077; printf 'API_ID=%s\nAPI_HASH=%s\nBOT_TOKEN=%s\nADMIN_PASS=%s\nPORT=%s\n' \
    "$API_ID" "$API_HASH" "$BOT_TOKEN" "$ADMIN_PASS" "$PORT" > $D/env )
fi
python3 -m venv $D/venv
$D/venv/bin/pip install -q telethon aiohttp
cat > $D/server.py <<'PY'
import asyncio, json, os, re
from urllib.parse import urlparse
from aiohttp import web
from telethon import TelegramClient, events, Button

D = '/opt/moviekancil/data'
DB = D + '/db.json'
CHUNK = 512 * 1024
db = {'name': 'MovieKancil', 'open': True, 'admin': None, 'next': 1, 'movies': {}}
if os.path.exists(DB):
    db.update(json.load(open(DB)))

def dev_name():
    try:
        return open(D + '/dev.txt', encoding='utf-8').read().strip()
    except OSError:
        return 'Shazrin Amri'

def split_cat(text):
    """'Tajuk (2025) #Aksi' -> ('Tajuk (2025)', 'Aksi')"""
    m = re.search(r'#(\w+)', text)
    if not m:
        return text, ''
    return ' '.join((text[:m.start()] + text[m.end():]).split()), m[1].title()

# semua format video & audio diterima
TYPES = {'mp4': 'video/mp4', 'm4v': 'video/mp4', 'mkv': 'video/x-matroska', 'webm': 'video/webm',
         'mov': 'video/quicktime', 'avi': 'video/x-msvideo', '3gp': 'video/3gpp', 'ts': 'video/mp2t',
         'flv': 'video/x-flv', 'wmv': 'video/x-ms-wmv', 'mpg': 'video/mpeg', 'mpeg': 'video/mpeg',
         'mp3': 'audio/mpeg', 'm4a': 'audio/mp4', 'aac': 'audio/aac', 'wav': 'audio/wav',
         'ogg': 'audio/ogg', 'opus': 'audio/ogg', 'flac': 'audio/flac'}
EXT_RE = re.compile(r'\.(' + '|'.join(TYPES) + r')$', re.I)

def media_type(f):
    mime = f.mime_type or ''
    if mime.startswith(('video/', 'audio/')):
        return mime
    m = EXT_RE.search(f.name or '')
    return TYPES[m[1].lower()] if m else None

# link yang boleh main dalam player: server sendiri sahaja
OWN_HOSTS = {'43.156.120.217'}

def check_link(url):
    """-> 'play' (server sendiri), 'web' (buka website rasmi) atau None (ditolak)"""
    try:
        u = urlparse(url)
        host = u.hostname
    except ValueError:
        return None
    if u.scheme not in ('http', 'https') or not host or ' ' in url:
        return None
    if host in OWN_HOSTS:
        return 'play'
    if EXT_RE.search(u.path) or u.path.lower().endswith(('.m3u8', '.mpd')):
        return None
    return 'web'

EP_RE = re.compile(r'(?:\bs\d{1,2})?(?:\b|(?<=\d))(?:episod|episode|ep|e(?=\d))\s*[\-:#]?\s*(\d{1,4})\b', re.I)

def split_ep(text):
    """'Nama Drama EP3 (2025)' -> ('Nama Drama (2025)', 3)"""
    text = ' '.join(EXT_RE.sub('', text).replace('_', ' ').split())
    m = EP_RE.search(text)
    if not m:
        return text, 0
    rest = ' '.join((text[:m.start()] + ' ' + text[m.end():]).split())
    return rest.strip(' -:|.'), int(m[1])

SEASON_RE = re.compile(r"(?<!['’])\b(?:season|musim|s)\s*(\d{1,2})(?!\d)", re.I)

def split_season(text):
    """'Nama Drama S2' -> ('Nama Drama', 2)"""
    m = SEASON_RE.search(text)
    if not m:
        return text, 0
    rest = ' '.join((text[:m.start()] + ' ' + text[m.end():]).split())
    return rest.strip(' -:|.'), int(m[1])

def parse_ep(text):
    """-> (tajuk, season, episod); season hanya dikira kalau ada episod"""
    clean = ' '.join(EXT_RE.sub('', text).replace('_', ' ').split())
    rest, season = split_season(clean)
    title, ep = split_ep(rest)
    if not ep:
        return clean, season, 0
    return title, season, ep

def name_of(m):
    title = info(m)[0]
    return split_season(title)[0] if m.get('ep') else title

def season_of(m):
    return m.get('season') or split_season(info(m)[0])[1] or 1

def episodes(title):
    return [m for m in db['movies'].values() if m.get('ep') and name_of(m).lower() == title.lower()]

def split_year(text):
    """'Tajuk (2024)' atau 'Tajuk 2024' -> ('Tajuk', 2024)"""
    m = re.search(r'[\s._\-]*[\(\[]?\b((?:19|20)\d\d)\b[\)\]]?\s*(\.mp4)?$', text, re.I)
    if not m or not text[:m.start()].strip():
        return text, 0
    return text[:m.start()].strip(), int(m[1])

def info(m):
    if 'year' in m:
        return m['title'], m['year']
    return split_year(m['title'])

def save():
    with open(DB + '.tmp', 'w') as f:
        json.dump(db, f)
    os.replace(DB + '.tmp', DB)

bot = TelegramClient(D + '/bot', int(os.environ['API_ID']), os.environ['API_HASH'])

HELP = ('Hantar video / MP3 dengan caption = tajuk movie (tahun).\n'
        'Contoh: Kancil Hero (2025) #Aksi\n'
        'Drama: Nama Drama EP1 (2025) #Melayu\n'
        'Upload banyak episod: /drama Nama Drama S2 (2025) #Melayu, hantar semua video ikut turutan, lepas tu /siap\n'
        '/buangdrama Nama Drama\n'
        'Link: /link Filter | Tajuk | https://...\n'
        'Poster: hantar gambar, caption = nombor movie\n'
        '/kategori 3 Komedi\n/dev Nama - teks developer\n'
        '/list - senarai\n/buang Nama - cari lalu pilih nak buang (atau /buang 3 5)\n/tajuk 3 Nama Baru\n/tahun 3 2025 - set tahun\n'
        '/nama Nama Apps\n/tutup - tutup apps\n/buka - buka apps')

PAGE = 8
pending = {}  # id mesej menu -> pilihan buang

def search(text):
    """cari ikut nama; 'Nama S2' tapis season 2 sahaja"""
    name, season = split_season(text)
    if season:
        hit = [i for i, m in db['movies'].items() if m.get('ep') and season_of(m) == season
               and name.lower() in name_of(m).lower()]
        if hit:
            return hit
    hit = [i for i, m in db['movies'].items() if text.lower() in name_of(m).lower()]
    return sorted(hit, key=lambda i: (name_of(db['movies'][i]).lower(), season_of(db['movies'][i]),
                                      db['movies'][i].get('ep', 0)))

def label(i):
    m = db['movies'][i]
    ep = f" S{season_of(m)} EP{m['ep']}" if m.get('ep') else ''
    return f'{name_of(m)[:35]}{ep} (no. {i})'

def menu(p):
    ids = [i for i in p['ids'] if i in db['movies']]
    pages = max(1, (len(ids) + PAGE - 1) // PAGE)
    p['page'] %= pages
    part = ids[p['page'] * PAGE:(p['page'] + 1) * PAGE]
    rows = [[Button.inline(('✅ ' if i in p['sel'] else '⬜ ') + label(i), f't:{i}'.encode())] for i in part]
    if pages > 1:
        rows.append([Button.inline('◀', b'prev'), Button.inline(f"{p['page'] + 1}/{pages}", b'none'),
                     Button.inline('▶', b'next')])
    rows.append([Button.inline(f"Buang yang dipilih ({len(p['sel'])})", b'del')])
    rows.append([Button.inline(f'Buang SEMUA ({len(ids)})', b'all'), Button.inline('Batal', b'x')])
    return rows

def remove(ids):
    gone = [i for i in ids if db['movies'].pop(i, None) is not None]
    save()
    return len(gone)

async def ask_remove(e, hit):
    p = {'ids': hit, 'sel': set(), 'page': 0}
    sent = await e.respond(f'Jumpa {len(hit)}. Tekan yang nak dibuang:', buttons=menu(p))
    pending[sent.id] = p

@bot.on(events.CallbackQuery())
async def on_button(e):
    if e.sender_id != db['admin']:
        return await e.answer()
    p = pending.get(e.message_id)
    if not p:
        return await e.answer('Menu dah tamat. Taip /buang sekali lagi.', alert=True)
    d = e.data.decode()
    if d == 'x':
        del pending[e.message_id]
        return await e.edit('Dibatalkan.', buttons=None)
    if d == 'del':
        if not p['sel']:
            return await e.answer('Belum pilih apa-apa.', alert=True)
        del pending[e.message_id]
        return await e.edit(f"{remove(p['sel'])} dibuang.", buttons=None)
    if d == 'all':
        n = len([i for i in p['ids'] if i in db['movies']])
        return await e.edit(f'Pasti nak buang semua {n}?', buttons=[
            [Button.inline(f'Ya, buang {n}', b'yes'), Button.inline('Tak jadi', b'back')]])
    if d == 'yes':
        del pending[e.message_id]
        return await e.edit(f"{remove(p['ids'])} dibuang.", buttons=None)
    if d == 'none':
        return await e.answer()
    if d.startswith('t:'):
        p['sel'] ^= {d[2:]}
    elif d in ('prev', 'next'):
        p['page'] += 1 if d == 'next' else -1
    await e.edit('Tekan yang nak dibuang:', buttons=menu(p))

@bot.on(events.NewMessage(incoming=True, func=lambda e: e.is_private))
async def on_msg(e):
    text = (e.raw_text or '').strip()
    cmd, _, arg = text.partition(' ')
    if cmd == '/admin':
        if arg == os.environ['ADMIN_PASS']:
            db['admin'] = e.sender_id
            save()
            await e.delete()
            await e.respond('Akses developer diterima.\n\n' + HELP)
        return
    if e.sender_id != db['admin']:
        return
    if e.file and (e.file.mime_type or '').startswith('image/'):
        if text not in db['movies']:
            return await e.reply('Caption gambar mesti nombor movie, contoh: 3 (tengok /list)')
        m = db['movies'][text]
        for x in (episodes(name_of(m)) if m.get('ep') else [m]):
            x['poster'] = e.id
        save()
        return await e.reply('Poster disimpan.')
    if e.file:
        mime = media_type(e.file)
        if not mime:
            return await e.reply('Hantar fail video atau audio je.')
        i = str(db['next'])
        db['next'] += 1
        drama = db.get('drama')
        if drama:
            # nombor episod ambil dari caption / nama fail, kalau tiada ikut turutan
            _, season, ep = parse_ep(text or e.file.name or '')
            season = (season if ep else 0) or drama.get('season') or 1
            if not ep:
                ep = max((m['ep'] for m in episodes(drama['title']) if season_of(m) == season), default=0) + 1
            title, year, cat = drama['title'], drama['year'], drama['cat']
        else:
            title, cat = split_cat(text or EXT_RE.sub('', e.file.name or '') or 'Movie ' + i)
            title, season, ep = parse_ep(title)
            title, year = split_year(title)
            season = season or 1
            title = title or 'Drama ' + i
        item = {'title': title, 'year': year, 'cat': cat, 'msg': e.id, 'size': e.file.size, 'mime': mime}
        if ep:
            item['ep'] = ep
            item['season'] = season
            old = episodes(title)
            if old:
                # ikut maklumat drama yang sama
                item['title'] = old[0]['title']
                item['year'] = year or old[0].get('year', 0)
                item['cat'] = cat or old[0].get('cat', '')
                if 'poster' in old[0]:
                    item['poster'] = old[0]['poster']
        db['movies'][i] = item
        save()
        name = f"{item['title']} - S{season} Episod {ep}" if ep else title
        return await e.reply(f"Ditambah: {i}. {name} [{item['year'] or 'tiada tahun'}]")
    num, _, rest = arg.partition(' ')
    if cmd == '/list':
        out = '\n'.join(f"{i}. {name_of(m)}{f" S{season_of(m)} EP{m['ep']}" if m.get('ep') else ''} [{info(m)[1] or '-'}] {m.get('cat', '')}" for i, m in db['movies'].items())
        for n in range(0, len(out), 4000):
            await e.reply(out[n:n + 4000])
        if not out:
            await e.reply('Belum ada movie.')
    elif cmd == '/link':
        part = [p.strip() for p in arg.split('|', 2)]
        if len(part) != 3 or not all(part):
            return await e.reply('Cara guna: /link Filter | Tajuk | https://...')
        kind = check_link(part[2])
        if not kind:
            return await e.reply('Link ditolak. Link video mesti dari server sendiri; link luar mesti halaman website.')
        i = str(db['next'])
        db['next'] += 1
        title, year = split_year(part[1])
        db['movies'][i] = {'title': title, 'year': year, 'cat': part[0].title(), 'url': part[2], 'web': kind == 'web'}
        save()
        await e.reply(f"Ditambah: {i}. {title} [{part[0].title()}] - {'buka website' if kind == 'web' else 'main dalam apps'}")
    elif cmd == '/drama' and arg:
        title, cat = split_cat(arg)
        title, year = split_year(title)
        title, season = split_season(title)
        title, year2 = split_year(title)
        season = season or 1
        db['drama'] = {'title': title, 'year': year or year2, 'cat': cat, 'season': season}
        save()
        await e.reply(f'Mod drama: {title} (Season {season}). Hantar video episod ikut turutan. Bila habis, taip /siap')
    elif cmd == '/siap':
        db['drama'] = None
        save()
        await e.reply('Siap. Video lepas ni dikira macam biasa.')
    elif cmd == '/buangdrama' and arg:
        name, season = split_season(arg.strip())
        found = [i for i, m in db['movies'].items() if m.get('ep') and name_of(m).lower() == name.lower()
                 and season in (0, season_of(m))]
        for i in found:
            del db['movies'][i]
        save()
        await e.reply(f'{len(found)} episod dibuang.')
    elif cmd == '/buang' and arg:
        nums = arg.replace(',', ' ').split()
        if all(n in db['movies'] for n in nums):
            await e.reply(f'{remove(nums)} dibuang.')
        elif search(arg.strip()):
            await ask_remove(e, search(arg.strip()))
        else:
            await e.reply('Tak jumpa.')
    elif not text.startswith('/') and len(text) > 1 and search(text):
        await ask_remove(e, search(text))
    elif cmd == '/tahun' and num in db['movies'] and re.fullmatch(r'(19|20)\d\d', rest):
        m = db['movies'][num]
        m['title'], m['year'] = info(m)[0], int(rest)
        save()
        await e.reply('Tahun ditukar.')
    elif cmd == '/tajuk' and num in db['movies'] and rest:
        m = db['movies'][num]
        title, year = split_year(rest)
        m['title'], m['year'] = title, year or info(m)[1]
        save()
        await e.reply('Tajuk ditukar.')
    elif cmd == '/kategori' and num in db['movies']:
        db['movies'][num]['cat'] = rest.strip().lstrip('#').title()
        save()
        await e.reply('Kategori ditukar.')
    elif cmd == '/dev' and arg:
        with open(D + '/dev.txt', 'w', encoding='utf-8') as f:
            f.write(arg)
        await e.reply('Teks developer ditukar.')
    elif cmd == '/nama' and arg:
        db['name'] = arg
        save()
        await e.reply('Nama apps ditukar.')
    elif cmd in ('/tutup', '/buka'):
        db['open'] = cmd == '/buka'
        save()
        await e.reply('Siap.')
    else:
        await e.reply(HELP)

async def listing(req):
    movies = [{'id': i, 'title': name_of(m), 'season': season_of(m) if m.get('ep') else 0, 'year': info(m)[1], 'cat': m.get('cat', ''), 'ep': m.get('ep', 0), 'url': m.get('url', ''), 'web': m.get('web', False)}
              for i, m in db['movies'].items()] if db['open'] else []
    return web.json_response({'name': db['name'], 'dev': dev_name(), 'open': db['open'], 'movies': movies})

def parse_range(header, size):
    m = re.fullmatch(r'bytes=(\d*)-(\d*)', header or '')
    if not m or not (m[1] or m[2]):
        return 0, size - 1
    if not m[1]:
        return max(size - int(m[2]), 0), size - 1
    return int(m[1]), min(int(m[2]), size - 1) if m[2] else size - 1

async def stream(req):
    m = db['movies'].get(req.match_info['id'])
    if not m or 'msg' not in m or not db['open']:
        raise web.HTTPNotFound()
    size = m['size']
    rng = req.headers.get('Range')
    start, end = parse_range(rng, size)
    if start > end or start >= size:
        raise web.HTTPRequestRangeNotSatisfiable(headers={'Content-Range': f'bytes */{size}'})
    msg = await bot.get_messages(db['admin'], ids=m['msg'])
    if not msg or not msg.media:
        raise web.HTTPNotFound()
    headers = {'Content-Type': m.get('mime', 'video/mp4'), 'Accept-Ranges': 'bytes',
               'Content-Length': str(end - start + 1)}
    if rng:
        headers['Content-Range'] = f'bytes {start}-{end}/{size}'
    res = web.StreamResponse(status=206 if rng else 200, headers=headers)
    await res.prepare(req)
    if req.method == 'HEAD':
        return res
    skip = start % CHUNK
    left = end - start + 1
    try:
        async for chunk in bot.iter_download(msg.media, offset=start - skip,
                                             request_size=CHUNK, file_size=size):
            data = bytes(chunk[skip:skip + left])
            skip = 0
            await res.write(data)
            left -= len(data)
            if left <= 0:
                break
    except ConnectionError:
        pass
    return res

async def poster(req):
    m = db['movies'].get(req.match_info['id'])
    if not m or not db['open']:
        raise web.HTTPNotFound()
    own = m.get('poster')
    if not own and 'msg' not in m:
        raise web.HTTPNotFound()
    msg = await bot.get_messages(db['admin'], ids=own or m['msg'])
    img = await bot.download_media(msg, bytes, thumb=-1) if msg and msg.media else None
    if not img:
        raise web.HTTPNotFound()
    return web.Response(body=img, content_type='image/jpeg')

async def main():
    await bot.start(bot_token=os.environ['BOT_TOKEN'])
    app = web.Application()
    app.add_routes([web.get('/api/movies', listing), web.get('/v/{id}', stream), web.get('/p/{id}', poster)])
    runner = web.AppRunner(app)
    await runner.setup()
    await web.TCPSite(runner, '0.0.0.0', int(os.environ['PORT'])).start()
    await bot.run_until_disconnected()

bot.loop.run_until_complete(main())
PY
mkdir -p $D/data
cat > /usr/local/bin/mkdev <<'SH'
#!/bin/sh
# tukar teks developer dalam apps: mkdev Nama Baru
[ -n "$*" ] || { echo "Guna: mkdev Nama Baru"; exit 1; }
echo "$*" > /opt/moviekancil/data/dev.txt && chown mkancil: /opt/moviekancil/data/dev.txt && echo "Siap. Refresh apps."
SH
chmod 755 /usr/local/bin/mkdev
chown -R mkancil: $D/data
chmod 700 $D/data
cat > /etc/systemd/system/moviekancil.service <<UNIT
[Unit]
Description=MovieKancil
After=network-online.target
Wants=network-online.target
[Service]
User=mkancil
EnvironmentFile=$D/env
ExecStart=$D/venv/bin/python $D/server.py
Restart=always
RestartSec=5
[Install]
WantedBy=multi-user.target
UNIT
systemctl daemon-reload
systemctl enable -q moviekancil
systemctl restart moviekancil
if command -v ufw >/dev/null && ufw status | grep -q "Status: active"; then ufw allow $PORT/tcp >/dev/null; fi
sleep 8
if curl -fs http://127.0.0.1:$PORT/api/movies >/dev/null; then
  echo "SIAP. Buka bot, hantar: /admin PASSWORD"
else
  echo "Belum jalan. Semak: journalctl -u moviekancil -n 30"
fi
