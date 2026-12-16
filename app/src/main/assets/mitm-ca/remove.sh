#!/system/bin/sh
# One-click restore for the SBR public CA module.
# Removes the boot module first, stops its reconciliation loop, then
# unmounts only tmpfs CA stores that contain this exact public certificate
# in init, both Zygotes and every already-started app mount namespace.
# The private key is never present here: it stays in AndroidKeyStore.

has_certificate() {
  for candidate in "$1/$3."*; do
    [ -f "$candidate" ] || continue
    cmp -s "$candidate" "$2" && return 0
  done
  return 1
}

count_certificates() {
  total=0
  for candidate in "$1"/*; do
    [ -f "$candidate" ] || continue
    total=$((total + 1))
  done
  printf '%s\n' "$total"
}

mount_type() {
  awk -v target="$1" '
    $5 == target {
      for (i = 6; i <= NF; i++) if ($i == "-") { type = $(i + 1) }
    }
    END { print type }
  ' /proc/self/mountinfo 2>/dev/null
}

unmount_store() (
  target=$1
  cert=$2
  hash=$3
  [ -d "$target" ] || exit 0
  has_certificate "$target" "$cert" "$hash" || exit 0
  attempts=0
  while has_certificate "$target" "$cert" "$hash" && [ "$attempts" -lt 3 ]; do
    if [ "$(mount_type "$target")" != tmpfs ]; then
      printf 'not-tmpfs: %s contains the CA in its underlying store\n' "$target"
      exit 21
    fi
    before=$(count_certificates "$target")
    umount "$target" || exit 1
    after=$(count_certificates "$target")
    if [ "$after" -ne $((before - 1)) ]; then
      printf 'count-mismatch: %s before=%s after=%s expected=%s\n' \
        "$target" "$before" "$after" "$((before - 1))"
      exit 20
    fi
    attempts=$((attempts + 1))
  done
  if has_certificate "$target" "$cert" "$hash"; then
    printf 'still-mounted: %s\n' "$target"
    exit 1
  fi
  printf 'unmounted: %s\n' "$target"
)

if [ "$1" = --local ]; then
  hash=$2
  sdk=$3
  required=$4
  cert=/proc/self/fd/9
  if [ "$required" != 1 ] && [ ! -d /system/etc/security/cacerts ] &&
    [ ! -d /apex/com.android.conscrypt/cacerts ]; then
    exit 12
  fi
  result=0
  for target in /system/etc/security/cacerts /apex/com.android.conscrypt/cacerts; do
    if [ "$target" = /apex/com.android.conscrypt/cacerts ] && [ "$sdk" -lt 34 ] &&
      [ ! -d "$target" ]; then continue; fi
    unmount_store "$target" "$cert" "$hash"
    code=$?
    case $code in
      0) ;;
      20|21) result=$code ;;
      *) [ "$result" = 0 ] && result=10 ;;
    esac
  done
  exit "$result"
fi

target=${1:-/data/adb/modules/sbr_mitm_ca}
# Module directory used before the SBR rename; cleaned up with the new one.
legacy=/data/adb/modules/bbox_mitm_ca
staged_cert=$2
case $target in
  /data/adb/modules/sbr_mitm_ca|/data/adb/modules/bbox_mitm_ca) ;;
  *) printf 'SBR_ROOT_ERROR=拒绝删除非 SBR CA 模块路径：%s\n' "$target"; exit 1 ;;
esac

# If invoked from inside the module, relocate before deleting it.
case $0 in
  "$target"/*)
    relocated=/dev/.sbr-ca-remove.$$.sh
    cp "$0" "$relocated" || exit 1
    chmod 700 "$relocated" || exit 1
    exec /system/bin/sh "$relocated" "$target" "$staged_cert"
    ;;
esac

cert=
hash=
# Prefer the module's own public certificate: after regenerating the CA in
# the app, the mounted store still contains the old CA.
if [ -d "$target/cacert" ]; then
  set -- "$target"/cacert/*.0
  if [ "$#" -eq 1 ] && [ -f "$1" ]; then
    cert=$1
    hash=${cert##*/}
    hash=${hash%.0}
  fi
fi
if [ -z "$cert" ] && [ -d "$legacy/cacert" ]; then
  set -- "$legacy"/cacert/*.0
  if [ "$#" -eq 1 ] && [ -f "$1" ]; then
    cert=$1
    hash=${cert##*/}
    hash=${hash%.0}
  fi
fi
if [ -z "$cert" ] && [ -n "$staged_cert" ] && [ -f "$staged_cert" ]; then
  cert=$staged_cert
  hash=${cert##*/}
  hash=${hash%.0}
fi
case $hash in
  ''|*[!0-9a-f]*)
    printf 'SBR_ROOT_ERROR=找不到要卸载的 SBR CA 公钥，已停止，未删除模块\n'
    exit 1
    ;;
esac
[ "${#hash}" -eq 8 ] || {
  printf 'SBR_ROOT_ERROR=SBR CA 证书文件名无效，已停止，未删除模块\n'
  exit 1
}
sdk=$(getprop ro.build.version.sdk)
case $sdk in ''|*[!0-9]*) sdk=0 ;; esac

# Disable and stop the boot reconciliation loop before unmounting, so it
# cannot remount the CA underneath the restore.
for module in "$target" "$legacy"; do
  if [ -d "$module" ]; then
    : > "$module/disable" 2>/dev/null || true
    : > "$module/remove" 2>/dev/null || true
  fi
done
for pid in $(pidof sh 2>/dev/null); do
  [ "$pid" = "$$" ] && continue
  cmdline=$(tr '\0' ' ' < "/proc/$pid/cmdline" 2>/dev/null)
  case $cmdline in
    *"$target/service.sh"*|*"$legacy/service.sh"*) kill "$pid" 2>/dev/null || true ;;
  esac
done

script_path=$0
case $script_path in /*) ;; *) script_path=$(pwd)/$script_path ;; esac

enter_namespace() (
  exec 7<"/proc/$1/ns/mnt" || exit 13
  exec 4<"/proc/$1/root" || exit 13
  [ "$(stat -L -c %i /proc/self/fd/7)" = "$2" ] || exit 13
  exec 6<"/proc/$$/exe" 8<"$script_path" 9<"$cert" || exit 1
  nsenter --mount=/proc/self/fd/7 --root=/proc/self/fd/4 --wd=/proc/self/fd/4 -- \
    /system/bin/sh -c 'exec -a sh /proc/self/fd/6 /proc/self/fd/8 --local "$@"' \
    sh "$hash" "$sdk" "$3"
)

seen=' '
ready=0
pending=0
failed=0
skipped=0
visit_namespace() {
  pid=$1
  namespace=$2
  required=$3
  case $seen in *" $namespace "*) return ;; esac
  root=/proc/$pid/root
  if [ "$required" = 0 ] && [ -d "$root" ] &&
    [ ! -d "$root/system/etc/security/cacerts" ] &&
    [ ! -d "$root/apex/com.android.conscrypt/cacerts" ]; then
    skipped=$((skipped + 1))
    seen="$seen$namespace "
    return
  fi
  if ! has_certificate "$root/system/etc/security/cacerts" "$cert" "$hash" &&
    ! has_certificate "$root/apex/com.android.conscrypt/cacerts" "$cert" "$hash"; then
    if [ "$(stat -L -c %i "/proc/$pid/ns/mnt" 2>/dev/null)" != "$namespace" ]; then
      pending=$((pending + 1))
      return
    fi
    ready=$((ready + 1))
    seen="$seen$namespace "
    return
  fi
  output=$(enter_namespace "$pid" "$namespace" "$required" 2>&1)
  code=$?
  if [ "$code" = 13 ] || [ ! -e "/proc/$pid/ns/mnt" ]; then
    pending=$((pending + 1))
    printf 'pending: namespace %s pid %s disappeared or changed\n' "$namespace" "$pid"
    return
  fi
  seen="$seen$namespace "
  [ -z "$output" ] || printf 'namespace %s pid %s: %s\n' "$namespace" "$pid" "$output"
  case $code in
    0) ready=$((ready + 1)) ;;
    12) skipped=$((skipped + 1)) ;;
    *) failed=$((failed + 1));
      printf 'failed: namespace %s pid %s exit %s\n' "$namespace" "$pid" "$code" ;;
  esac
}

visit_pid() {
  identity=$(stat -L -c %i "/proc/$1/ns/mnt" 2>/dev/null) || {
    pending=$((pending + 1))
    printf 'pending: cannot inspect pid %s\n' "$1"
    return
  }
  visit_namespace "$1" "$identity" 1
}

zygotes=$(pidof zygote zygote64 2>/dev/null)
for pid in $zygotes; do visit_pid "$pid"; done
visit_pid "$$"
visit_pid 1
namespaces=$(stat -L -c '%i %n' /proc/[0-9]*/ns/mnt 2>/dev/null)
while read -r identity path; do
  [ -n "$identity" ] || continue
  pid=${path#/proc/}
  pid=${pid%/ns/mnt}
  visit_namespace "$pid" "$identity" 0
done <<EOF
$namespaces
EOF

printf 'summary: ready=%s pending=%s failed=%s skipped=%s\n' \
  "$ready" "$pending" "$failed" "$skipped"
if [ "$failed" -ne 0 ]; then
  printf 'SBR_ROOT_ERROR=部分命名空间未能卸载 SBR CA，模块已停用；请重启后恢复，或检查 Root 隔离策略\n'
  # Still remove the boot modules so a reboot restores the stock stores.
  rm -rf "$target" "$legacy"
  exit 1
fi
rm -rf "$target" "$legacy" || {
  printf 'SBR_ROOT_ERROR=CA 已卸载，但开机模块删除失败\n'
  exit 1
}
printf 'SBR_ROOT_OK=已卸载 SBR 系统 CA 并恢复原证书库\n'
