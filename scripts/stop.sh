#!/system/bin/sh
# TouchFix - stop. The touchscreen returns to normal immediately.
pkill -f "com[.]mk[.]touchfix[.]Main" && echo "TouchFix stopped." || echo "TouchFix was not running."
