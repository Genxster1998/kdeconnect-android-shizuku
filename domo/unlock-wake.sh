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


# Some phones have a setting of their own that allows this.
input keyevent KEYCODE_WAKEUP || exit 1
wm dismiss-keyguard
sleep 0.7
state

