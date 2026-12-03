#!/bin/bash
# Локальная проверка ядра: компиляция core (commonMain+jvmMain, commonTest+jvmTest) и запуск тестов.
# Использование: ktest.sh [фильтр-класса]
set -e
unset JAVA_TOOL_OPTIONS
T=$HOME/tools; KC=$T/kotlinc; R=${PLANOVO_DIR:-/home/claude/planovo}/core/src
OUT=$T/out; rm -rf $OUT; mkdir -p $OUT/main $OUT/test
DT=$T/kotlinx-datetime-jvm-0.6.1-local.jar
SER=/opt/gradle/lib/kotlinx-serialization-core-jvm-1.6.2.jar:/opt/gradle/lib/kotlinx-serialization-json-jvm-1.6.2.jar
PLUG=-Xplugin=$KC/lib/kotlinx-serialization-compiler-plugin.jar
MAIN=$(find $R/commonMain $R/jvmMain -name "*.kt" 2>/dev/null || true)
TEST=$(find $R/commonTest $R/jvmTest -name "*.kt" 2>/dev/null || true)
$KC/bin/kotlinc-jvm $PLUG -nowarn -jvm-target 17 -cp $DT:$SER -d $OUT/main $MAIN 2>&1 | grep -v "^Picked up" || true
[ -n "$(ls -A $OUT/main)" ] || { echo "Ошибка компиляции main"; exit 1; }
$KC/bin/kotlinc-jvm $PLUG -nowarn -jvm-target 17 -Xfriend-paths=$OUT/main -cp $OUT/main:$DT:$SER:$KC/lib/kotlin-test.jar:$KC/lib/kotlin-test-junit.jar:$T/testkit/stub.jar -d $OUT/test $TEST 2>&1 | grep -v "^Picked up" || true
[ -n "$(ls -A $OUT/test)" ] || { echo "Ошибка компиляции test"; exit 1; }
[ -d $R/jvmTest/resources ] && cp -r $R/jvmTest/resources/. $OUT/test/
java -Dstdout.encoding=UTF-8 -Dfile.encoding=UTF-8 -cp $OUT/test:$OUT/main:$DT:$SER:$KC/lib/kotlin-stdlib.jar:$KC/lib/kotlin-test.jar:$T/testkit/stub.jar:$T/testkit/runner.jar RunnerKt $OUT/test $1
