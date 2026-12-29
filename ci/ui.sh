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
tap "Films"; tap "Zoo ancien"; sleep 6; k 19 19; k 20 20 23; k 126; shot 02-st-oui 2
k 22 23; shot 03-choix-st 1; k 20 23; shot 04-st-anglais 3
k 21 22 23; k 20 20 23; shot 05-taille 1; k 20 23; shot 06-st-grands 3
k 21 23; shot 07-st-non 2; k 23; sleep 9; shot 08-barre-masquee 1
k 22 22 22 22 22 22 22 22 22 22; shot 09-avance 2; k 4; k 4; sleep 2; k 23; shot 10-reprise 1; k 88; shot 11-debut 1
go; tap "Séries"; tap "Serie Alpha"; tap "Alpha ep 1"; sleep 5; k 19 19; shot 12-episode 1; k 22 22 23; shot 13-suivant 3
sleep 7; k 4; shot 14-liste 1
go; tap "40 cha"; tap "Chaine 3"; sleep 5; k 23 23; shot 15-direct-pause 1; k 20 23; shot 16-direct-sans-st 1; k 126; sleep 1; k 4; sleep 1; k 19; shot 17-zap 2
adb logcat -d > out/log.txt; grep "E AndroidRuntime: Process: app.lecteurm3u" out/log.txt || echo NO_CRASH
