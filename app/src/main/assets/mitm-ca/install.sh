#!/system/bin/sh
# One-click root install for the SBR public CA.
# The app stages only the public certificate and these scripts in its
# private directory, then runs this file through su after an explicit tap.
# The private key never leaves AndroidKeyStore / the app private directory.
# Boot persistence is the standard Magisk/KernelSU/APatch module layout:
# post-fs-data.sh (early) + service.sh (Zygote/app namespace reconcile).

stage=${0%/*}
target=/data/adb/modules/sbr_mitm_ca
# Module directory used before the SBR rename; removed after a successful install.
legacy=/data/adb/modules/bbox_mitm_ca
new=/data/adb/modules/.sbr_mitm_ca.new.$$
backup=/data/adb/modules/.sbr_mitm_ca.backup.$$

fail() {
  printf 'SBR_ROOT_ERROR=%s\n' "$1"
  exit 1
}

manager=
if [ -d /data/adb/magisk ] || command -v magisk >/dev/null 2>&1; then
  manager=Magisk
elif [ -d /data/adb/ksu ] || command -v ksud >/dev/null 2>&1; then
  manager=KernelSU
elif [ -d /data/adb/ap ] || command -v apd >/dev/null 2>&1; then
  manager=APatch
fi
[ -n "$manager" ] || fail '未检测到 Magisk/KernelSU/APatch，已停止；无 Root 请按手动引导安装用户 CA'
printf 'SBR_ROOT_MANAGER=%s\n' "$manager"

set -- "$stage"/cacert/*.0
[ "$#" -eq 1 ] && [ -f "$1" ] || fail '暂存区缺少 SBR CA 公钥，已停止'
cert=$1
hash=${cert##*/}
hash=${hash%.0}
case $hash in ''|*[!0-9a-f]*) fail 'SBR CA 证书文件名无效，已停止' ;; esac
[ "${#hash}" -eq 8 ] || fail 'SBR CA 证书文件名无效，已停止'
grep -q 'BEGIN CERTIFICATE' "$cert" || fail 'SBR CA 公钥格式无效，已停止'
if grep -q 'PRIVATE KEY' "$cert"; then
  fail '暂存区出现私钥标记，已停止安装'
fi

mkdir -p /data/adb/modules || fail '无法创建 Root 模块目录'
rm -rf "$new" "$backup"
mkdir -p "$new/cacert" || fail '无法创建 CA 模块暂存目录'
for name in inject.sh post-fs-data.sh service.sh remove.sh NOTICE LICENSE module.prop skip_mount; do
  cp "$stage/$name" "$new/$name" || { rm -rf "$new"; fail "复制模块文件失败：$name"; }
done
cp "$cert" "$new/cacert/$hash.0" || { rm -rf "$new"; fail '复制 SBR CA 公钥失败'; }
chmod 755 "$new/inject.sh" "$new/post-fs-data.sh" "$new/service.sh" "$new/remove.sh" ||
  { rm -rf "$new"; fail '设置模块脚本权限失败'; }
chmod 644 "$new/module.prop" "$new/NOTICE" "$new/LICENSE" "$new/cacert/$hash.0" ||
  { rm -rf "$new"; fail '设置模块文件权限失败'; }
chown -R 0:0 "$new" || { rm -rf "$new"; fail '设置模块文件属主失败'; }
case $(getenforce 2>/dev/null) in
  Enforcing|Permissive)
    chcon -R u:object_r:adb_data_file:s0 "$new" ||
      { rm -rf "$new"; fail '设置模块 SELinux 标签失败'; }
    ;;
esac

stop_service() {
  for pid in $(pidof sh 2>/dev/null); do
    [ "$pid" = "$$" ] && continue
    cmdline=$(tr '\0' ' ' < "/proc/$pid/cmdline" 2>/dev/null)
    case $cmdline in
      *"$target/service.sh"*|*"$legacy/service.sh"*) kill "$pid" 2>/dev/null || true ;;
    esac
  done
}

rollback() {
  reason=$1
  # Unmount whatever the new CA mounted, drop the new module, restore the
  # previous module (if any) and remount it.
  if [ -f "$target/remove.sh" ]; then
    sh "$target/remove.sh" "$target" "$target/cacert/$hash.0" >/dev/null 2>&1 || true
  else
    rm -rf "$target"
  fi
  if [ -d "$backup" ]; then
    rm -rf "$target"
    mv "$backup" "$target" || true
    rm -f "$target/disable" "$target/remove"
    sh "$target/inject.sh" --apps >/dev/null 2>&1 || true
    nohup /system/bin/sh "$target/service.sh" >/dev/null 2>&1 &
  fi
  fail "$reason"
}

stop_service
if [ -d "$target" ]; then
  mv "$target" "$backup" || { rm -rf "$new"; fail '备份旧 CA 模块失败，已停止'; }
fi
if ! mv "$new" "$target"; then
  [ -d "$backup" ] && mv "$backup" "$target"
  fail '安装 CA 模块失败，已恢复旧模块'
fi
rm -f "$target/disable" "$target/remove"

# Immediate injection covers init, zygote/zygote64 and already-started apps.
# inject.sh verifies staged and mounted certificate counts are original+1
# for every store (including the Android 14+/17 APEX Conscrypt store) and
# rolls back that store on mismatch; a count mismatch anywhere rolls back
# the whole install here.
output=$(sh "$target/inject.sh" --apps 2>&1)
code=$?
printf '%s\n' "$output"
case $code in
  0)
    ;;
  20)
    rollback '证书数量校验失败（应为原证书数+1），已回滚，未安装 SBR CA'
    ;;
  2)
    # Some namespaces were not ready yet; the boot service keeps retrying.
    printf 'SBR_ROOT_PENDING=部分命名空间尚未就绪，开机服务会继续注入\n'
    ;;
  *)
    ready=$(printf '%s\n' "$output" | sed -n 's/.*summary: ready=\([0-9]*\).*/\1/p' | tail -1)
    if [ -z "$ready" ] || [ "$ready" = 0 ]; then
      rollback 'SBR CA 注入失败，已回滚，未安装'
    fi
    printf 'SBR_ROOT_PENDING=部分命名空间注入失败，开机服务会继续重试；如仍无效请重启\n'
    ;;
esac

rm -rf "$backup" "$legacy"
nohup /system/bin/sh "$target/service.sh" >/dev/null 2>&1 &
printf 'SBR_ROOT_OK=已通过 %s 安装 SBR CA 到系统证书库，开机自动重挂载\n' "$manager"
