# Ключ подписи Planovo

Сам ключ в репозитории не лежит (репозиторий открытый). Его хранят:

- секрет репозитория `KEYSTORE_BASE64` — файл `planovo-release.jks` в base64;
- секрет `KEYSTORE_PASSWORD` — пароль;
- резервная копия у Дмитрия (файл и пароль) и закрытый архив `AkenoryGit/planovo-archive` (файл).

Псевдоним ключа — `planovo`, хранилище — PKCS12. Сборка «Сборка» достаёт файл из секрета во временную папку машины
(шаг «Подпись»). Нет секретов — APK подписан временным отладочным ключом, и релиз не создаётся.

Как задать `KEYSTORE_BASE64` (один раз, на Mac):

1. Взять файл `planovo-release.jks` — из резервной копии или из архива: github.com/AkenoryGit/planovo-archive →
   `app/signing/planovo-release.jks` → Download.
2. Терминал: `base64 -i ~/Downloads/planovo-release.jks | pbcopy` — текст уже скопирован.
3. github.com/AkenoryGit/planovo → Settings → Secrets and variables → Actions → New repository secret →
   имя `KEYSTORE_BASE64`, вставить → Add secret.

Без этого ключа и пароля новая версия не встанет поверх старой — не удалять и не менять.
