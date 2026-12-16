#!/system/bin/sh
# Foreground, bounded IPv4 policer. Arguments: seconds MAC down_kbps up_kbps [MAC down up ...]
set -eu
PATH=/system/bin:/system/xbin
export PATH
fail() { echo "Refused: $*" >&2; exit 2; }
[ "$(id -u)" = 0 ] || fail "requires authorized root"
wifi=$(dumpsys wifi | awk '$1=="mApInterfaceName:" || $1=="getConnectedClientList().size():"')
ap=$(echo "$wifi" | awk '$1=="mApInterfaceName:" && $2!="null" {print $2}')
[ "$(echo "$ap" | wc -l)" = 1 ] && echo "$ap" | grep -Eq '^[a-zA-Z][a-zA-Z0-9_]{0,14}$' || fail "no unique AP"
dumpsys tethering | grep -F " $ap - TetheredState - lastError = 0" >/dev/null || fail "AP is not tethered"
index() { ip -4 addr show dev "$ap" | awk -F: 'NR==1 {print $1}'; }
idx=$(index)
[ -n "$idx" ] || fail "no ifindex"
count=$(echo "$wifi" | awk -v ap="$ap" '$1=="mApInterfaceName:" {active=($2==ap)} active && $1=="getConnectedClientList().size():" {print $2}')
echo "$count" | grep -Eq '^[0-9]+$' || fail "no station count"
tc qdisc show dev "$ap" 2>/dev/null | grep -q '^qdisc clsact ' || fail "missing clsact"
owned=""
clients=""
listing() { tc -s filter show dev "$ap" "$1" 2>/dev/null; }
resolve() {
    awk -v suffix="$1" '$0~/pref 1 u32 chain 0 fh / && $10 ~ ("^[0-9a-f]+" suffix "$") {print $10}'
}
rollback() {
    trap - EXIT HUP INT TERM
    set +e
    failed=0
    for rule in $owned; do
        dir=$(echo "$rule" | cut -d, -f1)
        suffix=$(echo "$rule" | cut -d, -f2)
        if [ "$(index)" != "$idx" ]; then echo "AP changed, no deletion on replacement"; failed=1; continue; fi
        before=$(listing "$dir") || { failed=1; continue; }
        handle=$(echo "$before" | resolve "$suffix")
        [ -n "$handle" ] || { failed=1; continue; }
        echo "$before" | awk -v h="$handle" -v d="$dir" '/^filter / {show=index($0,"fh " h " ")>0} show && /Sent /{print d,h,$0}'
        tc filter del dev "$ap" "$dir" protocol ip pref 1 handle "$handle" u32 || failed=1
        after=$(listing "$dir") || failed=1
        echo "$after" | grep -Fq "fh $handle " && failed=1
    done
    # This kernel can leave empty u32 tables behind after the last leaf.
    for dir in ingress egress; do
        case "$owned" in *"$dir,"*) ;; *) continue;; esac
        [ "$(index)" = "$idx" ] || continue
        rows=$(listing "$dir") || { failed=1; continue; }
        if echo "$rows" | grep -q '^filter protocol ip pref 1 u32 ' &&
           ! echo "$rows" | grep -q 'pref 1 .*fh .*::'; then
            tc filter del dev "$ap" "$dir" protocol ip pref 1 u32 || failed=1
        fi
    done
    if [ "$failed" != 0 ]; then echo "Rollback incomplete" >&2; exit 3; fi
    echo "Trial filters removed"
}
check_pair() {
    iw dev "$ap" station get "$1" 2>/dev/null | grep -Fqi "Station $1 " &&
    ip -4 neigh show dev "$ap" | awk -v m="$1" -v addr="$2" '$1==addr && $2=="lladdr" && $3==m && $4~/^(STALE|REACHABLE|DELAY|PROBE)$/ {ok++} END{exit ok!=1}'
}
if [ "$#" = 1 ] && [ "$1" = list ]; then
    echo "AP $ap"
    [ "$count" -gt 0 ] || exit 0
    ip -4 neigh show dev "$ap" | while read -r addr type station state; do
        [ "$type" = lladdr ] || continue
        if check_pair "$station" "$addr"; then echo "PEER $station $addr $state"; fi
    done
    exit 0
fi
[ "$#" -ge 4 ] && [ "$#" -le 31 ] && [ $((($#-1)%3)) = 0 ] || fail "invalid request"
duration=$1
shift
[ "$(($#/3))" -le "$count" ] || fail "refresh the connected devices"
echo "$duration" | grep -Eq '^[1-9][0-9]{0,2}$' && [ "$duration" -le 300 ] || fail "duration must be 1-300s"
for dir in ingress egress; do
    existing=$(listing "$dir") || fail "cannot read filters"
    if echo "$existing" | grep -q ' pref 1 '; then fail "priority in use"; fi
done
slot=0
while [ "$#" -gt 0 ]; do
    mac=$1; down=$2; up=$3; shift 3
    echo "$mac" | grep -Eq '^[0-9a-f]{2}(:[0-9a-f]{2}){5}$' || fail "invalid MAC"
    case "$clients" in *"$mac"*) fail "duplicate client";; esac
    for rate in "$up" "$down"; do
        echo "$rate" | grep -Eq '^(0|[1-9][0-9]{1,5})$' && [ "$rate" -le 100000 ] || fail "invalid kbps"
    done
    ip4=$(ip -4 neigh show dev "$ap" | awk -v m="$mac" '$3==m {print $1}')
    check_pair "$mac" "$ip4" || fail "no unique active client"
    ip -4 neigh show dev "$ap" | awk -v m="$mac" '$3==m && $4=="REACHABLE" {ok++} END{exit ok!=1}' ||
        fail "Client not recently confirmed. Use Wi-Fi on the client and retry."
    slot=$((slot+1))
    clients="$clients $mac,$ip4,$down,$up,$slot"
done
trap rollback EXIT
trap 'exit 1' HUP INT TERM
for record in $clients; do
    IFS=, read -r mac ip4 down up slot <<EOF
$record
EOF
    for dir in ingress egress; do
        if [ "$dir" = ingress ]; then handle=$(printf '::a%02x' "$slot"); else handle=$(printf '::b%02x' "$slot"); fi
        if [ "$dir" = ingress ]; then key=src; rate=$up; else key=dst; rate=$down; fi
        [ "$rate" = 0 ] && continue
        burst=$((rate*4))
        [ "$burst" -ge 8192 ] || burst=8192
        [ "$(index)" = "$idx" ] && check_pair "$mac" "$ip4" || fail "client changed"
        tc filter add dev "$ap" "$dir" protocol ip pref 1 handle "$handle" u32 \
            match ip "$key" "$ip4/32" match ether "$key" "$mac" \
            action police rate "$rate"kbit burst "$burst" mtu 65535 conform-exceed drop/continue
        owned="$dir,$handle $owned"
        [ -n "$(listing "$dir" | resolve "$handle")" ] || fail "readback"
        echo "client $slot $dir $rate kbps installed"
    done
done
echo "Trial active for $duration seconds"
while [ "$duration" -gt 0 ]; do
    if [ "${PHM_INTERACTIVE:-0}" = 1 ]; then
        if read -r -t 1 signal; then break; else
            # Android mksh returns 1 on a closed pipe and >128 on timeout.
            [ "$?" -gt 128 ] || break
        fi
    else
        sleep 1
    fi
    [ "$(index)" = "$idx" ] || fail "AP changed"
    for record in $clients; do
        IFS=, read -r mac ip4 unused <<EOF
$record
EOF
        check_pair "$mac" "$ip4" || fail "station changed"
    done
    duration=$((duration-1))
done
