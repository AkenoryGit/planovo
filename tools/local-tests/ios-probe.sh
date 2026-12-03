#!/bin/bash
# Проверка кода iPhone без Mac: компилирует файлы Kotlin под iOS (симулятор) с библиотеками платформы
# (UIKit, AuthenticationServices, UserNotifications…). Годится для файлов iosMain, которым нужны только
# platform.* и стандартная библиотека — Compose, корутины и Ktor из облачной среды не скачать (их проверяет CI).
# Нужные типы из общего кода — заглушками в отдельном файле рядом.
#
#   bash tools/local-tests/ios-probe.sh заглушки.kt ui/src/iosMain/.../AppleId.kt ui/src/iosMain/.../SystemUi.kt
#
# Первый запуск скачивает Kotlin/Native 2.1.0 для Linux с релизов GitHub (≈280 МБ) в ~/tools/kn.
# Как Kotlin видит классы Apple: ~/tools/kn/*/bin/klib dump-metadata ~/tools/kn/*/klib/platform/ios_arm64/<библиотека>.
set -e
unset JAVA_TOOL_OPTIONS
KN=$HOME/tools/kn/kotlin-native-prebuilt-linux-x86_64-2.1.0
if [ ! -x $KN/bin/kotlinc-native ]; then
  mkdir -p $HOME/tools/kn && cd $HOME/tools/kn
  curl -sSL -o kn.tgz https://github.com/JetBrains/kotlin/releases/download/v2.1.0/kotlin-native-prebuilt-linux-x86_64-2.1.0.tar.gz
  tar -xzf kn.tgz && rm kn.tgz
  cd - >/dev/null
fi
OUT=$(mktemp -d)
$KN/bin/kotlinc-native -target ios_simulator_arm64 -p library -o $OUT/probe "$@"
rm -rf $OUT
echo "Собралось под iOS"
