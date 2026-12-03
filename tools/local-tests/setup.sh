#!/bin/bash
# Готовит локальную проверку ядра в облачной среде Claude, где Gradle и Maven закрыты.
# Компилятор Kotlin берётся из релизов GitHub, kotlinx-datetime собирается из исходников,
# вместо JUnit — маленькая заглушка и свой запускатель тестов. Ставится в ~/tools (≈1 мин).
set -e
unset JAVA_TOOL_OPTIONS
HERE=$(cd "$(dirname "$0")" && pwd)
T=$HOME/tools; mkdir -p $T/testkit; cd $T
if [ ! -x kotlinc/bin/kotlinc-jvm ]; then
  curl -sSL -o kc.zip https://github.com/JetBrains/kotlin/releases/download/v2.1.0/kotlin-compiler-2.1.0.zip
  unzip -q kc.zip && rm kc.zip
fi
KC=$T/kotlinc/bin/kotlinc-jvm
if [ ! -f kotlinx-datetime-jvm-0.6.1-local.jar ]; then
  [ -d kotlinx-datetime ] || git clone -q --depth 1 --branch v0.6.1 https://github.com/Kotlin/kotlinx-datetime.git
  D=kotlinx-datetime/core
  COMMON=$(find $D/common/src -name "*.kt" | paste -sd, -)
  $KC -Xmulti-platform -Xexpect-actual-classes -Xcommon-sources=$COMMON $(find $D/common/src $D/jvm/src -name "*.kt") \
    -cp /opt/gradle/lib/kotlinx-serialization-core-jvm-1.6.2.jar -module-name kotlinx-datetime \
    -d kotlinx-datetime-jvm-0.6.1-local.jar -nowarn -Xallow-kotlin-package 2>&1 | grep -E "error" || true
fi
$KC $HERE/JUnitStub.kt -d testkit/stub.jar -nowarn 2>&1 | grep -E "error" || true
$KC $HERE/Runner.kt -cp testkit/stub.jar -d testkit/runner.jar -nowarn 2>&1 | grep -E "error" || true
cp $HERE/run.sh $T/ktest.sh && chmod +x $T/ktest.sh
echo "Готово. Запуск тестов ядра: ~/tools/ktest.sh [часть имени класса]"
