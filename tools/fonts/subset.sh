#!/usr/bin/env bash
# Шрифты «Графита» (этап 22, docs/decisions.md → «Дизайн «Графит»»): Inter — текст и заголовки, Space Grotesk — суммы
# (в Space Grotesk нет кириллицы — только цифры и знаки; буквы в суммах телефон берёт из системного шрифта);: берём TTF из npm-пакетов @expo-google-fonts (SIL OFL 1.1),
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

fetch @expo-google-fonts/inter 0.4.2 inter
fetch @expo-google-fonts/space-grotesk 0.4.1 grotesk

rm -f "$OUT"/caveat_*.ttf "$OUT"/golos_*.ttf "$OUT"/jetbrains_mono_*.ttf
rm -f "$LIC/Caveat-OFL.txt" "$LIC/GolosText-OFL.txt" "$LIC/JetBrainsMono-OFL.txt"

subset "$WORK/inter/package/400Regular/Inter_400Regular.ttf" inter_regular
subset "$WORK/inter/package/500Medium/Inter_500Medium.ttf" inter_medium
subset "$WORK/inter/package/600SemiBold/Inter_600SemiBold.ttf" inter_semibold
subset "$WORK/inter/package/700Bold/Inter_700Bold.ttf" inter_bold
subset "$WORK/grotesk/package/500Medium/SpaceGrotesk_500Medium.ttf" space_grotesk_medium
subset "$WORK/grotesk/package/600SemiBold/SpaceGrotesk_600SemiBold.ttf" space_grotesk_semibold
subset "$WORK/grotesk/package/700Bold/SpaceGrotesk_700Bold.ttf" space_grotesk_bold

cp "$WORK/inter/package/LICENSE_FONT" "$LIC/Inter-OFL.txt"
cp "$WORK/grotesk/package/LICENSE_FONT" "$LIC/SpaceGrotesk-OFL.txt"
echo "Готово: $(du -ch "$OUT"/*.ttf | tail -1)"
