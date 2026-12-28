#!/system/bin/sh
# Run on the Android host, passing the mapped path to the destination snapshot.
set -eu
p=${1:?snapshot destination required}
t=$(mktemp "$p.XXXXXX")
trap 'rm -f "$t"' EXIT
{
    printf 'epoch '; date +%s
    printf 'load '; cat /proc/loadavg
    printf 'cores '; grep -c '^processor' /proc/cpuinfo
    grep '^MemAvailable:' /proc/meminfo
    dumpsys thermalservice | grep '^Thermal Status:' || true
    dumpsys power | grep 'mWakefulness=' || true
} > "$t"
chmod 644 "$t"
mv "$t" "$p"
