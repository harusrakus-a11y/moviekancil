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
from aiohttp import web
from telethon import TelegramClient, events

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

HELP = ('Hantar video MP4 dengan caption = tajuk movie (tahun).\n'
        'Contoh: Kancil Hero (2025) #Aksi\n'
        'Poster: hantar gambar, caption = nombor movie\n'
        '/kategori 3 Komedi\n/dev Nama - teks developer\n'
        '/list - senarai\n/buang 3 - buang movie\n/tajuk 3 Nama Baru\n/tahun 3 2025 - set tahun\n'
        '/nama Nama Apps\n/tutup - tutup apps\n/buka - buka apps')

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
        db['movies'][text]['poster'] = e.id
        save()
        return await e.reply('Poster disimpan.')
    if e.file:
        if e.file.mime_type != 'video/mp4':
            return await e.reply('Format MP4 je.')
        i = str(db['next'])
        db['next'] += 1
        title, cat = split_cat(text or e.file.name or 'Movie ' + i)
        title, year = split_year(title)
        db['movies'][i] = {'title': title, 'year': year, 'cat': cat, 'msg': e.id, 'size': e.file.size}
        save()
        return await e.reply(f"Ditambah: {i}. {title} [{year or 'tiada tahun'}]")
    num, _, rest = arg.partition(' ')
    if cmd == '/list':
        out = '\n'.join(f"{i}. {info(m)[0]} [{info(m)[1] or '-'}] {m.get('cat', '')}" for i, m in db['movies'].items())
        await e.reply(out[:4000] or 'Belum ada movie.')
    elif cmd == '/buang' and num in db['movies']:
        del db['movies'][num]
        save()
        await e.reply('Dibuang.')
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
    movies = [{'id': i, 'title': info(m)[0], 'year': info(m)[1], 'cat': m.get('cat', '')}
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
    if not m or not db['open']:
        raise web.HTTPNotFound()
    size = m['size']
    rng = req.headers.get('Range')
    start, end = parse_range(rng, size)
    if start > end or start >= size:
        raise web.HTTPRequestRangeNotSatisfiable(headers={'Content-Range': f'bytes */{size}'})
    msg = await bot.get_messages(db['admin'], ids=m['msg'])
    if not msg or not msg.media:
        raise web.HTTPNotFound()
    headers = {'Content-Type': 'video/mp4', 'Accept-Ranges': 'bytes',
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
