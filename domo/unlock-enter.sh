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

awake() { dumpsys power 2>/dev/null | grep -q 'mWakefulness=Awake'; }
# That alone takes over a second on old phones, which is time enough.
again() { [ "$(getprop ro.build.version.sdk)" -lt 26 ] || wm dismiss-keyguard; }
light() {
  if ! awake; then
    # Some phones have a setting of their own that allows this.
    input keyevent KEYCODE_WAKEUP || exit 1
    try=0
    while [ $try -lt 10 ] && ! awake; do sleep 0.05; try=$((try + 1)); done
  fi
  wm dismiss-keyguard
  [ "$(state)" = deviceLocked=0 ] && return
  sleep 0.4
  again
  sleep 0.4
}

IFS= read -r code
if awake; then again; sleep 0.3; else light; fi
if [ "$(state)" != deviceLocked=0 ]; then
  input text "$code" && input keyevent KEYCODE_ENTER || exit 1
  echo typed
  try=0
  while [ $try -lt 25 ] && [ "$(state)" != deviceLocked=0 ]; do
    sleep 0.1
    try=$((try + 1))
  done
fi
state
