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
tap "Films"; tap "Zoo ancien"; sleep 4; k 22 22 22 22 22 22 22 22 22 22; sleep 22; s 02-avant-coupure
go; s 03-accueil-reprendre; tap "Reprendre :"; s 04-reprise-directe 4; k 4; sleep 7; k 4; s 05-liste-encours 2
k 23; s 06-question 1; k 20 23; s 07-debut 4; k 4; k 4; sleep 2
go; tap "Séries"; tap "Serie Alpha"; tap "Alpha ep 1"; sleep 5; k 19 19; k 20 22 22 23; sleep 5; k 22 22; k 89 89 90 90 90 90 90; sleep 15; k 4; k 4; s 08-episodes 2; k 4; s 09-series 1
go; s 10-accueil-serie; tap "Reprendre :"; s 11-episode-repris 5
k 90 90 90; $A input keyevent 19; for n in $(seq 9); do $A input keyevent --longpress 90; done; for n in $(seq 48); do $A input keyevent 90; done; sleep 16; s 12-fin 1; k 4; k 4; s 13-fini 1
adb logcat -d > out/log.txt; grep "E AndroidRuntime: Process: app.lecteurm3u" out/log.txt || echo NO_CRASH
