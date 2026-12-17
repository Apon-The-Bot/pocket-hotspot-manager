#!/system/bin/sh
# Phone-only managed Wi-Fi rules. stdin closure requests rollback.
set -eu
PATH=/system/bin:/system/xbin
export PATH
fail() { echo "ERROR $*" >&2; exit 2; }
[ "$(id -u)" = 0 ] || fail "requires authorized root"
wifi=$(dumpsys wifi | awk '$1=="mApInterfaceName:" || $1=="getConnectedClientList().size():" || $1=="BlockedClientList"')
blocked=$(echo "$wifi" | awk '$1=="BlockedClientList" && $2=="=" {
    gsub(/[],[]/," "); for(i=3;i<=NF;i++) if($i~/^[0-9a-fA-F:]{17}$/)print "DENIED",tolower($i)
    exit
}')
if [ "$1" = list ]; then echo "$blocked"; fi
ap=$(echo "$wifi" | awk '$1=="mApInterfaceName:" && $2!="null" {print $2}')
if [ "$1" = list ] && [ -z "$ap" ] && echo "$wifi" | grep -q '^mApInterfaceName: null'; then
    echo OFF
    exit 0
fi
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
        tc filter del dev "$ap" "$dir" protocol all pref 1 handle "$handle" u32 || failed=1
        after=$(listing "$dir") || failed=1
        echo "$after" | grep -Fq "fh $handle " && failed=1
    done
    # This kernel can leave empty u32 tables behind after the last leaf.
    for dir in ingress egress; do
        case "$owned" in *"$dir,"*) ;; *) continue;; esac
        [ "$(index)" = "$idx" ] || continue
        rows=$(listing "$dir") || { failed=1; continue; }
        if echo "$rows" | grep -q '^filter protocol all pref 1 u32 ' &&
           ! echo "$rows" | grep -q 'pref 1 .*fh .*::'; then
            tc filter del dev "$ap" "$dir" protocol all pref 1 u32 || failed=1
        fi
    done
    if [ "$failed" != 0 ]; then echo "ERROR Rollback incomplete" >&2; exit 3; fi
    echo "REMOVED"
}

echo "AP $ap $idx $count"
if [ "$1" = list ]; then
    stations=""
    if [ "$count" -gt 0 ]; then
        # The vendor driver's station list can report an unrelated MAC.
        stations=$(CLASSPATH="$2" app_process /system/bin bd.phm.pocket.HotspotClients 2>/dev/null || :)
        echo "$stations"
    fi
    if [ "$count" -gt 0 ] || [ -n "$blocked" ]; then
        # Match the latest acknowledgement on this AP to BOTH the MAC and IPv4.
        # Never emit raw logs or interpret a client-supplied hostname as shell input.
        {
            echo "$stations"
            echo "$blocked"
            dumpsys network_stack 2>/dev/null || :
            ip -4 neigh show dev "$ap"
        } | awk -v tag="[$ap.DHCP] Transmitting DhcpAckPacket with lease " '
            $1=="STATION" || $1=="DENIED" {wanted[$2]=1;next}
            index($0,tag) {
                split($0,f, "hwAddr: |, netAddr: |, expTime: |,hostname: ")
                split(f[3],addr,"/")
                key=tolower(f[2]) SUBSEP addr[1]
                name=f[5]
                host[key]=(length(name)<=63 && name~/^[a-zA-Z0-9_][a-zA-Z0-9_.-]*$/ && tolower(name)!~/^(null|unknown|localhost)$/ ? name : "")
                if(tolower(f[2]) in wanted)latest[tolower(f[2])]=host[key]
                next
            }
            $2=="lladdr" && $4~/^(REACHABLE|STALE|PROBE|DELAY)$/ {
                seen[$3]=1
                print "PEER",$3,$1,$4,host[$3,$1]
            }
            END {for(mac in latest)if(!(mac in seen) && latest[mac]!="")print "LABEL",mac,latest[mac]}'
    fi
    exit 0
fi
[ "$1" = manage ] || fail "unknown operation"
shift
[ "$#" -ge 4 ] && [ "$#" -le 40 ] && [ $(( $# % 4 )) = 0 ] || fail "invalid device count"
# Reclaim only paired PHM rules bound to saved MACs. The Android kernel
# can report both u32 tables on each hook, so inspect each direction once.
recover_pairs() {
    inrows=$(listing ingress) || fail "cannot inspect ingress"
    outrows=$(listing egress) || fail "cannot inspect egress"
    printf '%s\n' "$inrows" "$outrows" | grep -q ' pref 1 ' || return 0
    recovered=$(
        printf 'HOOK a\n%s\nHOOK b\n%s\n' "$inrows" "$outrows" |
        awk -v saved="$known" '
        function finish(   mac,slot) {
            if(!h)return
            mac=tolower(first second)
            slot=substr(h,length(h))
            if(parts!=2 || length(mac)!=12 || !index(saved,"," mac ",") ||
               (actions!="M" && actions!="LM" && actions!="B"))bad=1
            if(hook=="a"){a[slot]=mac;na++}else{b[slot]=mac;nb++}
            h=""
        }
        /^HOOK /{finish();hook=$2;next}
        /^filter /{
            finish()
            if($4!="pref" || $5!="1")next
            if($3!="all" || $6!="u32" || $7!="chain" || $8!="0"){bad=1;next}
            if(NF==8 || ($10~/^[0-9a-f]+:$/ && $11=="ht" && $12=="divisor" && $13=="1"))next
            if($10!~/^[0-9a-f]+::[ab]8[0-9]$/){bad=1;next}
            if($10 !~ ("::" hook "8[0-9]$"))next
            h=$10;parts=0;actions="";first="";second=""
        }
        h && $1=="match" {
            parts++
            if(hook=="a" && $4==-8 && $2~/\/ffffffff$/)first=substr($2,1,8)
            else if(hook=="a" && $4==-4 && $2~/0000\/ffff0000$/)second=substr($2,1,4)
            else if(hook=="b" && $4==-16 && $2~/^0000....\/0000ffff$/)first=substr($2,5,4)
            else if(hook=="b" && $4==-12 && $2~/\/ffffffff$/)second=substr($2,1,8)
            else bad=1
        }
        h && /action order/ {
            if($4!="police")bad=1
            else if(/action drop\/pipe/)actions=actions "L"
            else if(/rate 100Mbit .*action continue\/continue/)actions=actions "M"
            else if(/rate 100Mbit .*action drop\/drop/)actions=actions "B"
            else bad=1
        }
        END{
            finish()
            if(bad || na==0 || na!=nb)exit 1
            for(i=0;i<na;i++)if(!(i in a) || a[i]!=b[i])exit 1
            for(i=0;i<na;i++)print "egress,::b8" i,"ingress,::a8" i
        }'
    ) || fail "priority in use: unrecognized filters, left unchanged"
    [ -n "$recovered" ] || fail "unverified priority 1"
    ( owned="$recovered"; rollback ) >/dev/null || fail "stale rule cleanup failed"
    echo RECOVERED
}
known=","
for address in ${PHM_SAVED:-} "$@"; do
    case "$address" in
        ??:??:??:??:??:??) known="$known$(echo "$address" | tr -d :),";;
    esac
done
recover_pairs
for dir in ingress egress; do
    existing=$(listing "$dir") || fail "cannot read filters"
    if echo "$existing" | grep -q ' pref 1 '; then fail "priority in use"; fi
done
# The two hooks share u32 tables. Count only the correct handle on each hook.
snapshot() {
    [ "$(index)" = "$idx" ] || return 1
    for dir in ingress egress; do
        case "$dir" in ingress) prefix=a;; egress) prefix=b;; esac
        rows=$(listing "$dir") || return 1
        echo "$rows" | awk -v p="$prefix" '
            /^filter /{h="";counter="";if($4=="pref" && $5=="1" && $6=="u32" && $10 ~ ("::" p "8[0-9]$")) h=$10}
            h!="" && /action order/ {
                counter=""
                if(/police/ && /continue\/continue/)counter="METER"
                if(/police/ && /drop\/pipe/)counter="OFFER"
            }
            h!="" && counter!="" && $1=="Sent" {print counter,substr(h,length(h)-2),$2; counter=""}
        '
    done
    echo END
}
install_rule() {
    tc filter add dev "$ap" "$dir" protocol all pref 1 handle "$suffix" u32 match ether "$key" "$mac" "$@" || fail "install failed on $dir slot $slot"
}
block_slot() {
    target=$1
    [ "$target" -lt "$slot" ] || fail "unknown slot"
    mac=$(echo "$clients" | awk -v n="$target" '{print $(n+1)}')
    [ -n "$mac" ] || fail "missing client"
    for dir in ingress egress; do
        if [ "$dir" = ingress ]; then key=src; suffix=::a8$target
        else key=dst; suffix=::b8$target; fi
        handle=$(listing "$dir" | resolve "$suffix")
        [ -n "$handle" ] && [ "$(index)" = "$idx" ] || fail "client rule changed"
        tc filter change dev "$ap" "$dir" protocol all pref 1 handle "$handle" u32 match ether "$key" "$mac" \
            action police rate 100000kbit burst 65536 mtu 65535 conform-exceed drop/drop
        listing "$dir" | awk -v h="$handle" '/^filter /{matchrule=($10==h)} matchrule && /action drop\/drop/{ok=1} END{exit !ok}' ||
            fail "block readback failed"
    done
    echo "BLOCKED $target"
}
trap '' PIPE
trap rollback EXIT
trap 'exit 1' HUP INT TERM
slot=0
while [ "$#" -gt 0 ]; do
    mac=$1; down=$2; up=$3; blocked=$4; shift 4
    echo "$mac" | grep -Eq '^[0-9a-f]{2}(:[0-9a-f]{2}){5}$' || fail "invalid address"
    case "$clients" in *"$mac"*) fail "duplicate client";; esac
    clients="$clients $mac"
    case "$blocked" in 0|1) ;; *) fail "invalid block flag";; esac
    for dir in ingress egress; do
        if [ "$dir" = ingress ]; then key=src; rate=$up; suffix=::a8$slot
        else key=dst; rate=$down; suffix=::b8$slot; fi
        echo "$rate" | grep -Eq '^(0|[1-9][0-9]{1,5})$' && [ "$rate" -le 100000 ] || fail "invalid kbps"
        [ "$(index)" = "$idx" ] || fail "AP changed"
        if [ "$blocked" = 1 ]; then
            install_rule action police rate 100000kbit burst 65536 mtu 65535 conform-exceed drop/drop
        elif [ "$rate" = 0 ]; then
            install_rule action police rate 100000kbit burst 65536 mtu 65535 conform-exceed continue/continue
        else
            burst=$((rate*8))
            [ "$burst" -ge 16384 ] || burst=16384
            install_rule action police rate "$rate"kbit burst "$burst" mtu 65535 conform-exceed drop/pipe action police rate 100000kbit burst 65536 mtu 65535 conform-exceed continue/continue
        fi
        owned="$dir,$suffix $owned"
        listing "$dir" | grep -F "$suffix " >/dev/null || fail "filter readback"
    done
    slot=$((slot+1))
done
echo READY
delay=2
while :; do
    snapshot || fail "Interface or counters lost"
    if read -r -t "$delay" signal; then
        case "$signal" in
            fast) delay=0.15;;
            normal) delay=2;;
            block[0-9]) block_slot "${signal#block}";;
            stop) break;;
            *) fail "invalid control request";;
        esac
    else [ "$?" -gt 128 ] || break; fi
done
snapshot || fail "Final counters unavailable"
