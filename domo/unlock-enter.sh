#!/system/bin/sh
# From the Mac app, PhoneUnlocker.swift, which this is a copy of for check.py.
state() {
  locked=$(dumpsys trust 2>/dev/null | tr '\n' ' ' | sed 's/.*(current)//' | grep -o 'deviceLocked=[01]' | head -n 1)
  if [ -z "$locked" ]; then
    policy=$(dumpsys window policy 2>/dev/null | tr '\n' ' ')
    case "$policy" in *showing=true*secure=true*) locked=deviceLocked=1 ;; *) locked=deviceLocked=0 ;; esac
  fi
  echo "$locked"
}


IFS= read -r code
input text "$code"
input keyevent KEYCODE_ENTER
for try in 1 2 3 4 5 6 7 8 9 10; do
  sleep 0.3
  [ "$(state)" = deviceLocked=0 ] && break
done
state

