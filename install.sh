#!/bin/bash
# =============================================================================
#  INSTALL SEKALI JALAN
#  SSH payload + VLESS ikut outbound Malaysia (auto pilih server yang keluar MY)
#
#  Cara guna (VPS Ubuntu 24.04, login sebagai root):
#       bash install.sh
#
#  Selamat dijalankan berulang kali (tak gandakan apa-apa).
#  Nak tambah server Malaysia baru: tambah satu baris dalam SERVERS di bawah,
#  lepas tu run semula  bash install.sh
# =============================================================================

# Format satu baris:  nama|uuid|path|host
SERVERS='
lngb|LANUNLFV1|/|net.lanun.online
lnv1|3e5dfe0c-fc6f-4ec9-87ee-64e6fa0ab5b4|/xvlessntls|cdn.opensignal.com.data.lanun.online
shin2|23632bbe-3288-4ad1-b941-f1d2c841e567|/|shin2.lanun.online
ls2|162e4be8-6a84-4284-8635-2a0e0cbaaf95|/|ls2.lanun.online
'
CF_V4="172.66.43.86"
CF_V6="2606:4700:3108::ac42:2b56"

# Domain yang dihantar ke server Malaysia. Selain ni keluar direct dari SG.
GEO_DOMAINS='["linearjitp-playback.astro.com.my","d25tgymtnqzu8s.cloudfront.net","d1k2us671qcoau.cloudfront.net","rtm.gov.my","glueapi.io","jpj.gov.my","zuscoffee.com","www.netflix.com","domain:netflix.com","www.tiktok.com","staevent.xyz"]'

# -----------------------------------------------------------------------------
export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
export DEBIAN_FRONTEND=noninteractive

XDIR=/usr/local/etc/xray
CFG=$XDIR/config.json
POOL=$XDIR/pool.json
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT

SSH_IN='{"listen":"127.0.0.1","port":12345,"protocol":"dokodemo-door","settings":{"network":"tcp","followRedirect":true},"streamSettings":{"sockopt":{"tproxy":"redirect"}},"sniffing":{"enabled":true,"destOverride":["http","tls"]},"tag":"ssh-redir"}'
OBS='{"subjectSelector":["proxy-"],"pingConfig":{"destination":"https://www.gstatic.com/generate_204","interval":"30s","sampling":2,"timeout":"5s"}}'
BAL='[{"tag":"geo-balancer","selector":["proxy-"],"strategy":{"type":"leastPing"},"fallbackTag":"direct"}]'
PRIV='["10.0.0.0/8","100.64.0.0/10","169.254.0.0/16","172.16.0.0/12","192.168.0.0/16","fc00::/7","fe80::/10"]'

say()  { printf '\n\033[1;32m==> %s\033[0m\n' "$*"; }
warn() { printf '\033[1;33m!! %s\033[0m\n' "$*"; }
die()  { printf '\n\033[1;31mGAGAL: %s\033[0m\n' "$*"; exit 1; }

[ "$(id -u)" = 0 ] || die "Jalankan sebagai root."

# -----------------------------------------------------------------------------
say "1/9  DNS dan hostname"
if ! getent hosts archive.ubuntu.com >/dev/null 2>&1; then
  warn "DNS rosak, set DNS manual"
  rm -f /etc/resolv.conf
  printf 'nameserver 1.1.1.1\nnameserver 8.8.8.8\n' > /etc/resolv.conf
  getent hosts archive.ubuntu.com >/dev/null 2>&1 || die "DNS masih tak jalan. Semak network VPS di panel provider."
fi
grep -q "$(hostname)" /etc/hosts || echo "127.0.0.1 $(hostname)" >> /etc/hosts

# -----------------------------------------------------------------------------
say "2/9  BBR"
cat > /etc/sysctl.d/99-bbr.conf <<'EOF'
net.core.default_qdisc=fq
net.ipv4.tcp_congestion_control=bbr
EOF
sysctl --system >/dev/null 2>&1
echo "Congestion control: $(sysctl -n net.ipv4.tcp_congestion_control)"

# -----------------------------------------------------------------------------
say "3/9  Pasang pakej"
echo "iptables-persistent iptables-persistent/autosave_v4 boolean true" | debconf-set-selections 2>/dev/null
echo "iptables-persistent iptables-persistent/autosave_v6 boolean true" | debconf-set-selections 2>/dev/null
apt-get update -qq || warn "apt update ada masalah, teruskan"
apt-get install -y -qq jq curl ca-certificates cron iptables iptables-persistent util-linux procps \
  || die "Pasang pakej gagal."
systemctl enable --now cron >/dev/null 2>&1

if command -v ufw >/dev/null 2>&1 && ufw status 2>/dev/null | grep -q "Status: active"; then
  for p in 22 80 109 110; do ufw allow "$p/tcp" >/dev/null 2>&1; done
  echo "ufw: port 22, 80, 109, 110 dibuka"
fi

# -----------------------------------------------------------------------------
say "4/9  Xray"
if ! command -v xray >/dev/null 2>&1; then
  curl -fsSL https://github.com/XTLS/Xray-install/raw/main/install-release.sh -o "$TMP/xray-install.sh" \
    || die "Tak boleh muat turun pemasang Xray."
  bash "$TMP/xray-install.sh" install || die "Pemasangan Xray gagal."
fi
mkdir -p "$XDIR"
if ! systemctl cat xray 2>/dev/null | grep -q -- '-config /usr/local/etc/xray/config.json'; then
  mkdir -p /etc/systemd/system/xray.service.d
  cat > /etc/systemd/system/xray.service.d/override.conf <<'EOF'
[Service]
User=root
ExecStart=
ExecStart=/usr/local/bin/xray run -config /usr/local/etc/xray/config.json
EOF
  systemctl daemon-reload
fi
xray version | head -1

# -----------------------------------------------------------------------------
say "5/9  Dropbear (port 109 dan 110) untuk SSH payload"
FRESH_DROPBEAR=0
if ! command -v dropbear >/dev/null 2>&1; then
  apt-get install -y -qq dropbear || die "Pasang dropbear gagal."
  cat > /etc/default/dropbear <<'EOF'
DROPBEAR_PORT=110
DROPBEAR_EXTRA_ARGS="-W 65536 -p 109"
EOF
  FRESH_DROPBEAR=1
fi
grep -qx /bin/false /etc/shells || echo /bin/false >> /etc/shells
grep -qx /usr/sbin/nologin /etc/shells || echo /usr/sbin/nologin >> /etc/shells
systemctl enable dropbear >/dev/null 2>&1
if [ "$FRESH_DROPBEAR" = 1 ]; then systemctl restart dropbear; else systemctl start dropbear >/dev/null 2>&1; fi

# -----------------------------------------------------------------------------
say "6/9  Senarai server Malaysia dan config Xray"
echo '[]' > "$POOL"
while IFS='|' read -r n id path host; do
  [ -z "$n" ] && continue
  jq --arg n "$n" --arg id "$id" --arg path "$path" --arg host "$host" --arg v4 "$CF_V4" --arg v6 "$CF_V6" '
    def v($tag; $addr): {"tag":$tag,"protocol":"vless","settings":{"vnext":[{"address":$addr,"port":80,"users":[{"id":$id,"encryption":"none","level":0}]}]},"streamSettings":{"network":"ws","security":"none","wsSettings":{"path":$path,"headers":{"Host":$host}}}};
    . + [v("proxy-"+$n+"-v6"; $v6), v("proxy-"+$n+"-v4"; $v4)]
  ' "$POOL" > "$POOL.tmp" && mv "$POOL.tmp" "$POOL" || die "Gagal bina senarai server pada baris: $n"
done <<< "$SERVERS"
echo "Server dalam pool: $(jq -r '[.[].tag] | join(" ")' "$POOL")"

NEWUUID=""
if [ ! -s "$CFG" ]; then
  # --- Config baru (VPS baru) ---
  NEWUUID=$(cat /proc/sys/kernel/random/uuid)
  jq -n --argjson ssh "$SSH_IN" --argjson geo "$GEO_DOMAINS" --argjson obs "$OBS" --argjson bal "$BAL" \
        --argjson priv "$PRIV" --slurpfile pool "$POOL" --arg uuid "$NEWUUID" '
  {
    "log": {"loglevel": "info"},
    "dns": {"servers": ["1.1.1.1","8.8.8.8"], "queryStrategy": "UseIPv4"},
    "inbounds": [
      $ssh,
      {"listen":"0.0.0.0","port":80,"protocol":"vless",
       "settings":{"clients":[{"id":$uuid,"email":"user1"}],"decryption":"none"},
       "streamSettings":{"network":"ws","wsSettings":{"path":"/"}},
       "sniffing":{"enabled":true,"destOverride":["http","tls","quic"]},
       "tag":"vless-ws-80"}
    ],
    "outbounds": ([{"tag":"direct","protocol":"freedom","settings":{"domainStrategy":"UseIPv4"}},
                   {"tag":"blocked","protocol":"blackhole","settings":{}}] + $pool[0]),
    "burstObservatory": $obs,
    "routing": {"domainStrategy":"AsIs","balancers":$bal,"rules":[
      {"type":"field","domain":$geo,"balancerTag":"geo-balancer","ruleTag":"rule_geo"},
      {"type":"field","ip":$priv,"outboundTag":"blocked","ruleTag":"rule_private_ip"},
      {"type":"field","protocol":["bittorrent"],"outboundTag":"blocked","ruleTag":"rule_bittorrent"}
    ]}
  }' > "$TMP/new.json" || die "Gagal bina config baru."
  echo "Config baru dibina (user VLESS pertama dijana automatik)."
else
  # --- Config sedia ada: tampal tanpa buang user kau ---
  cp "$CFG" "$CFG.bak.$(date +%s)"
  jq --argjson ssh "$SSH_IN" --argjson geo "$GEO_DOMAINS" --argjson obs "$OBS" --argjson bal "$BAL" \
     --slurpfile pool "$POOL" '
    .inbounds = (((.inbounds // []) | map(select(.tag != "ssh-redir"))) + [$ssh])
    | .dns = {"servers":["1.1.1.1","8.8.8.8"],"queryStrategy":"UseIPv4"}
    | .outbounds = (((.outbounds // []) | map(select(((.tag // "") | (startswith("proxy-") or . == "old-geo-bypass")) | not))) + $pool[0])
    | (.outbounds[] | select(.tag == "direct") | .settings) = {"domainStrategy":"UseIPv4"}
    | .burstObservatory = $obs
    | .routing.balancers = $bal
    | if any(.routing.rules[]?; .ruleTag == "rule_geo") then
        .routing.rules |= map(if .ruleTag == "rule_geo" then del(.outboundTag) | .balancerTag = "geo-balancer" | .domain = (((.domain // []) + $geo) | unique) else . end)
      else
        .routing.rules = ([{"type":"field","domain":$geo,"balancerTag":"geo-balancer","ruleTag":"rule_geo"}] + (.routing.rules // []))
      end
  ' "$CFG" > "$TMP/new.json" || die "Gagal tampal config sedia ada. Config asal tak diubah."
  echo "Config sedia ada ditampal (backup: $CFG.bak.*)."
fi

xray run -test -config "$TMP/new.json" > "$TMP/test.log" 2>&1 \
  || { cat "$TMP/test.log"; die "Config baru gagal test. Config asal TIDAK diubah."; }
cp "$TMP/new.json" "$CFG"
systemctl daemon-reload
systemctl enable xray >/dev/null 2>&1
systemctl restart xray
sleep 3
ss -tln | grep -q '127.0.0.1:12345' || die "Xray tak dengar di port 12345. Semak: journalctl -u xray -n 30 --no-pager"
echo "Xray hidup, inbound ssh-redir aktif."

# -----------------------------------------------------------------------------
say "7/9  Auto pilih server yang keluar Malaysia (setiap 5 minit)"
cat > /usr/local/bin/geo-pick.sh <<'GEO_EOF'
#!/bin/bash
export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
CFG=/usr/local/etc/xray/config.json
POOL=/usr/local/etc/xray/pool.json
LOG=/var/log/geo-pick.log
exec 9>/var/lock/geo-pick.lock
flock -n 9 || exit 0
WORK=$(mktemp -d); XP=""
trap '[ -n "$XP" ] && kill $XP 2>/dev/null; rm -rf "$WORK"' EXIT
log() { echo "$(date '+%F %T') $*" >> "$LOG"; }
[ -f "$LOG" ] && [ "$(wc -l < "$LOG")" -gt 2000 ] && { tail -n 1000 "$LOG" > "$LOG.tmp"; mv "$LOG.tmp" "$LOG"; }

N=$(jq length "$POOL") || exit 1
jq '. as $o | {log:{loglevel:"none"},inbounds:[range(0;($o|length)) as $i|{tag:("in"+($i|tostring)),listen:"127.0.0.1",port:(21000+$i),protocol:"socks",settings:{udp:false}}],outbounds:$o,routing:{rules:[range(0;($o|length)) as $i|{type:"field",inboundTag:[("in"+($i|tostring))],outboundTag:$o[$i].tag}]}}' "$POOL" > "$WORK/t.json"
xray run -config "$WORK/t.json" >/dev/null 2>&1 &
XP=$!; sleep 2

check() {
  i=$1; p=$((21000+i))
  for try in 1 2; do
    loc=$(curl -s --max-time 6 -x socks5h://127.0.0.1:$p https://www.cloudflare.com/cdn-cgi/trace | sed -n 's/^loc=//p')
    nf=$(curl -sL -A "Mozilla/5.0" --max-time 8 -x socks5h://127.0.0.1:$p -o /dev/null -w '%{url_effective}' https://www.netflix.com/ | sed -E 's#https://www.netflix.com/([a-z-]*).*#\1#')
    if [ "$loc" = "MY" ] && [[ "$nf" == my* ]]; then echo "OK" > "$WORK/r$i"; return; fi
  done
  echo "NO ${loc:-GAGAL} ${nf:-GAGAL}" > "$WORK/r$i"
}
pids=()
for i in $(seq 0 $((N-1))); do check $i & pids+=($!); done
wait "${pids[@]}"

GOOD=""; BAD=""
for i in $(seq 0 $((N-1))); do
  t=$(jq -r ".[$i].tag" "$POOL")
  if grep -q '^OK' "$WORK/r$i" 2>/dev/null; then GOOD="$GOOD $t"; else BAD="$BAD $t"; fi
done
if [ -z "$GOOD" ]; then log "SEMUA gagal atau bukan MY, config tak diubah. gagal:$BAD"; exit 0; fi
GOODS=$(printf '%s\n' $GOOD | sort)
CUR=$(jq -r '.outbounds[] | select((.tag // "") | startswith("proxy-")) | .tag' "$CFG" | sort)
if [ "$GOODS" = "$CUR" ]; then log "tiada perubahan. MY:$GOOD | bukan MY:${BAD:- -}"; exit 0; fi

KEEP=$(printf '%s\n' $GOOD | jq -R . | jq -s .)
jq --slurpfile pool "$POOL" --argjson keep "$KEEP" '.outbounds |= (map(select(((.tag // "") | startswith("proxy-")) | not)) + [$pool[0][] | select(.tag as $t | any($keep[]; . == $t))])' "$CFG" > "$WORK/new.json" || exit 1
if xray run -test -config "$WORK/new.json" >/dev/null 2>&1; then
  cp "$CFG" "$CFG.bak.geo"; cp "$WORK/new.json" "$CFG"; systemctl restart xray
  log "DIKEMASKINI. MY:$GOOD | dikeluarkan:${BAD:- -}"
else
  log "test config gagal, config tak diubah"
fi
GEO_EOF
chmod +x /usr/local/bin/geo-pick.sh
echo '*/5 * * * * root /usr/local/bin/geo-pick.sh' > /etc/cron.d/geo-pick
echo "Menguji semua server (lebih kurang 20 saat)..."
/usr/local/bin/geo-pick.sh
tail -2 /var/log/geo-pick.log 2>/dev/null
sleep 2
ss -tln | grep -q '127.0.0.1:12345' || die "Xray tak dengar di 12345 selepas auto-pilih. Semak: journalctl -u xray -n 30 --no-pager"

# -----------------------------------------------------------------------------
say "8/9  Redirect traffic SSH ke Xray (dan pengawal setiap minit)"
cat > /usr/local/bin/ssh-xray-guard.sh <<'GUARD_EOF'
#!/bin/bash
export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
LOG=/var/log/ssh-xray-guard.log
log() { echo "$(date '+%F %T') $*" >> "$LOG"; }
[ -f "$LOG" ] && [ "$(wc -l < "$LOG")" -gt 1000 ] && { tail -n 500 "$LOG" > "$LOG.tmp"; mv "$LOG.tmp" "$LOG"; }

# Kalau Xray tak hidup, lepaskan rule supaya SSH tak putus (keluar direct)
if ! ss -tln | grep -q '127.0.0.1:12345'; then
  iptables -t nat -S OUTPUT 2>/dev/null | grep -- '-j SSH_XRAY' | sed 's/^-A/-D/' | while read -r r; do
    eval "iptables -t nat $r" && log "Xray tiada, rule dilepaskan"
  done
  exit 0
fi

FIXED=""
iptables -t nat -L SSH_XRAY -n >/dev/null 2>&1 || { iptables -t nat -N SSH_XRAY; FIXED="chain"; }
iptables -t nat -C SSH_XRAY -d 127.0.0.0/8 -j RETURN 2>/dev/null || { iptables -t nat -A SSH_XRAY -d 127.0.0.0/8 -j RETURN; FIXED="$FIXED return"; }
iptables -t nat -C SSH_XRAY -p tcp -j REDIRECT --to-ports 12345 2>/dev/null || { iptables -t nat -A SSH_XRAY -p tcp -j REDIRECT --to-ports 12345; FIXED="$FIXED redirect"; }
# a) akaun biasa (uid 1000 ke atas)
iptables -t nat -C OUTPUT -p tcp -m owner --uid-owner 1000-60000 -j SSH_XRAY 2>/dev/null || { iptables -t nat -A OUTPUT -p tcp -m owner --uid-owner 1000-60000 -j SSH_XRAY; FIXED="$FIXED owner"; }
# b) dropbear jalan sebagai root, jadi tangkap ikut cgroup servis dia
DPID=$(pgrep -o dropbear)
if [ -n "$DPID" ]; then
  CG=$(cut -d: -f3- /proc/$DPID/cgroup | sed 's#^/##')
  case "$CG" in
    *dropbear*) iptables -t nat -C OUTPUT -p tcp -m cgroup --path "$CG" -j SSH_XRAY 2>/dev/null || { iptables -t nat -I OUTPUT -p tcp -m cgroup --path "$CG" -j SSH_XRAY; FIXED="$FIXED cgroup"; } ;;
  esac
fi
[ -n "$FIXED" ] && log "DIPASANG:$FIXED"
exit 0
GUARD_EOF
chmod +x /usr/local/bin/ssh-xray-guard.sh
echo '* * * * * root /usr/local/bin/ssh-xray-guard.sh' > /etc/cron.d/ssh-xray-guard
/usr/local/bin/ssh-xray-guard.sh

# -----------------------------------------------------------------------------
say "9/9  Simpan rule iptables"
netfilter-persistent save >/dev/null 2>&1 && echo "Rule disimpan (kekal selepas reboot)."

# -----------------------------------------------------------------------------
say "SIAP"
echo "Xray              : $(systemctl is-active xray)"
echo "Inbound redirect  : $(ss -tln | grep -q '127.0.0.1:12345' && echo OK || echo TIADA)"
echo "Rule iptables     :"
iptables -t nat -S OUTPUT | grep SSH_XRAY | sed 's/^/    /'
echo "Server MY aktif   :"
jq -r '.outbounds[].tag' "$CFG" | grep '^proxy-' | sed 's/^/    /'
echo "Cron              :"
ls /etc/cron.d/geo-pick /etc/cron.d/ssh-xray-guard | sed 's/^/    /'

if [ -n "$NEWUUID" ]; then
  IP=$(curl -4 -s --max-time 8 https://api.ipify.org)
  echo
  echo "VLESS user pertama (port 80, ws, path /):"
  echo "    vless://$NEWUUID@${IP:-IP_VPS}:80?encryption=none&type=ws&path=%2F#SG-Geo"
fi

cat <<'TIP'

Buat akaun SSH payload (port 109 atau 110):
    useradd -M -s /bin/false NAMA && passwd NAMA
Test akaun tu keluar Malaysia:
    sudo -u NAMA curl -sL -A "Mozilla/5.0" -o /dev/null -w '%{url_effective}\n' https://www.netflix.com/
Patut keluar .../my-en/   (sg bermakna belum MY)
Log:
    tail -20 /var/log/geo-pick.log
TIP
