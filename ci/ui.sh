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
tap "Films"; tap "Zoo ancien"; sleep 7; k 19; shot 02-barre 1
k 20 23; shot 03-soustitres-oui 1; k 22 23; shot 04-choix-st 1; k 20 23; shot 05-st-anglais 1
k 22 23; shot 06-audio 1; k 20 23; k 22 23; shot 07-zoom 1; k 22 23; shot 08-vitesse 1; k 20 23; shot 09-vitesse-ok 1
k 19 19; shot 10-curseur 1; k 22 22 22 22 22 22 22 22 22 22 22; shot 11-avance 1; sleep 8; shot 12-masquee 1
k 23; shot 13-pause 1; k 4; shot 14-pause-masquee 1; k 4; sleep 2; k 23; shot 15-reprise 3; k 4
sleep 5; k 4; k 4; k 4
tap "Séries"; tap "Serie Alpha"; tap "Alpha ep 1"; sleep 5; k 23 23; shot 16-episode 1; k 22 22 23; shot 17-suivant 3; sleep 7; k 4; shot 18-liste 1; k 4 4 4
tap "40 cha"; tap "Chaine 3"; sleep 5; k 23; shot 19-direct 1; k 20 23; shot 20-direct-sans-st 1; k 4; k 19; shot 21-zap 3
adb logcat -d > out/log.txt; grep "E AndroidRuntime: Process: app.lecteurm3u" out/log.txt || echo NO_CRASH
