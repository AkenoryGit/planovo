#!/usr/bin/env bash
# Шрифты «Тетради» (ТЗ дизайна, раздел 4): берём TTF из npm-пакетов @expo-google-fonts (SIL OFL 1.1),
# урезаем до латиницы, кириллицы и нужных знаков и кладём в ui/src/androidMain/res/font (общий модуль экранов).
# Нужны: npm, python3 с fonttools (pip install fonttools). Запуск из корня репозитория:
#   bash tools/fonts/subset.sh
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
OUT="$ROOT/ui/src/androidMain/res/font"
LIC="$ROOT/app/src/main/assets/licenses"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$OUT" "$LIC"

# Латиница, Latin-1, кириллица и знаки: «−» U+2212, «₽» U+20BD, «≈» U+2248, «→» U+2192, «←» U+2190,
# «№» U+2116, тире, кавычки, многоточие, «·», «×», неразрывный и узкие пробелы.
UNICODES="U+0020-007E,U+00A0-00FF,U+0400-045F,U+0490-0491,U+2002-200B,U+2010-2027,U+202F,U+2030-203A,U+2116,U+2190,U+2192,U+20BD,U+2212,U+2248"

fetch() { # пакет версия
  (cd "$WORK" && npm pack "$1@$2" --silent >/dev/null)
  local tgz
  tgz="$(ls "$WORK"/*.tgz | grep -F "$(echo "$1" | sed 's#@##; s#/#-#')-$2.tgz")"
  mkdir -p "$WORK/$3"
  tar -xzf "$tgz" -C "$WORK/$3"
}

subset() { # исходный файл, имя ресурса
  python3 -m fontTools.subset "$1" \
    --unicodes="$UNICODES" \
    --layout-features+=tnum,lnum,case \
    --layout-features-=calt,liga,dlig \
    --name-IDs='*' --name-languages='*' \
    --output-file="$OUT/$2.ttf"
  echo "$2.ttf: $(wc -c < "$OUT/$2.ttf") байт"
}

fetch @expo-google-fonts/caveat 0.4.2 caveat
fetch @expo-google-fonts/golos-text 0.4.2 golos
fetch @expo-google-fonts/jetbrains-mono 0.4.1 jbm

subset "$WORK/caveat/package/500Medium/Caveat_500Medium.ttf" caveat_medium
subset "$WORK/caveat/package/700Bold/Caveat_700Bold.ttf" caveat_bold
subset "$WORK/golos/package/400Regular/GolosText_400Regular.ttf" golos_regular
subset "$WORK/golos/package/500Medium/GolosText_500Medium.ttf" golos_medium
subset "$WORK/golos/package/600SemiBold/GolosText_600SemiBold.ttf" golos_semibold
subset "$WORK/jbm/package/600SemiBold/JetBrainsMono_600SemiBold.ttf" jetbrains_mono_semibold
subset "$WORK/jbm/package/700Bold/JetBrainsMono_700Bold.ttf" jetbrains_mono_bold

cp "$WORK/caveat/package/LICENSE_FONT" "$LIC/Caveat-OFL.txt"
cp "$WORK/golos/package/LICENSE_FONT" "$LIC/GolosText-OFL.txt"
cp "$WORK/jbm/package/LICENSE_FONT" "$LIC/JetBrainsMono-OFL.txt"
echo "Готово: $(du -ch "$OUT"/*.ttf | tail -1)"
