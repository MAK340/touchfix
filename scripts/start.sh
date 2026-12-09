#!/system/bin/sh
# TouchFix - start (run as the shell user: adb shell or LADB)
D=/data/local/tmp/touchfix
pkill -f "com[.]mk[.]touchfix[.]Main" 2>/dev/null
sleep 0.3
cd "$D" || exit 1
( setsid env CLASSPATH="$D/touchfix.jar" app_process /system/bin com.mk.touchfix.Main "$@" > "$D/touchfix.log" 2>&1 & )
sleep 1.5
cat "$D/touchfix.log"
if pgrep -f "com[.]mk[.]touchfix[.]Main" >/dev/null; then
  echo "TouchFix is running."
else
  echo "TouchFix is NOT running - see the log above."
fi
