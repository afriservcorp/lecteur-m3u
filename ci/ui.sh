set -x
A="adb shell"; k(){ for x in "$@"; do $A input keyevent $x; sleep 0.7; done; }
shot(){ sleep ${2:-2}; adb exec-out screencap -p > out/$1.png; $A uiautomator dump /sdcard/d.xml >/dev/null 2>&1; adb exec-out cat /sdcard/d.xml > out/$1.xml; }
tap(){ $A uiautomator dump /sdcard/d.xml >/dev/null 2>&1; adb exec-out cat /sdcard/d.xml > /tmp/d.xml; python3 - "$1" <<'P'
import re,sys,subprocess
s=open('/tmp/d.xml').read()
m=re.search(r'text="[^"]*'+re.escape(sys.argv[1])+r'[^"]*"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',s)
print('TAP',sys.argv[1],bool(m))
if m:
  a,b,c,d=map(int,m.groups()); subprocess.run(['adb','shell','input','tap',str((a+c)//2),str((b+d)//2)])
P
sleep 2; }
mkdir -p out; adb install -r app/build/outputs/apk/release/app-release.apk
adb logcat -c; $A am start -n app.lecteurm3u/.MainActivity; shot 01-setup 5
$A input text '10.0.2.2:8123/short'; sleep 1; k 4; tap "Charger la liste"; sleep 6
go(){ $A am force-stop app.lecteurm3u; $A am start -n app.lecteurm3u/.MainActivity; sleep 5; }
s(){ sleep ${2:-1}; adb exec-out screencap -p > out/$1.png; }
tap "Films"; tap "Zoo ancien"; sleep 6; k 23; k 20 22 22 22 22 22 22 23; s 02-infos; tap "Afficher le diagnostic"; k 126; s 03-debut; sleep 25; s 04-diag-ok
k 90 90 90; sleep 10; s 05-apres-avance
go; tap "5 films"; tap "Film Deux"; sleep 75; s 06-diag-lent
go; tap "40 cha"; tap "Chaine 3"; sleep 12; s 07-direct
adb logcat -d > out/log.txt; grep "E AndroidRuntime: Process: app.lecteurm3u" out/log.txt || echo NO_CRASH
