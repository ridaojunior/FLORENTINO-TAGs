# FLORENTINO TAGs

App Android pessoal para leitura, gravação, cópia, bloqueio e gerenciamento de tags NFC.

- Package: `com.florentino.nfcwriter`
- minSdk 24 · targetSdk 35 · Kotlin, sem dependências além do SDK do Android

## Funcionalidades

- **Ler tag** — UID, tecnologias, tipo (NTAG213/215/216), tamanho total/usado/livre, estado de bloqueio e todos os registros NDEF (URL, texto, MIME)
- **Gravar URL** — grava um registro NDEF do tipo URI
- **Gravar Texto** — grava um registro NDEF do tipo Text (UTF-8)
- **Copiar tag** — lê os registros NDEF de uma tag de origem e grava em uma tag de destino
- **Ler Memória** — páginas brutas (0x00–0x27) via NfcA `READ` (0x30)
- **Apagar tag** — grava uma mensagem NDEF vazia (apagar/formatar)
- **Senha** — define ou remove a senha `PWD_AUTH` (NTAG213/215/216 originais)
- **Bloquear tag** — define os lock bytes (somente leitura, **irreversível**), com método por `GET_VERSION` e método genérico Type 2 como alternativa

## Build

Requisitos: JDK 17+ (testado com JDK 24) e Android SDK com a plataforma 36.

**Android Studio:** abra a pasta do projeto e execute o módulo `app`.

**Linha de comando:**

```
gradlew.bat assembleDebug
```

O APK sai em `app/build/outputs/apk/debug/app-debug.apk`. Para instalar em um aparelho com depuração USB:

```
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

Crie o `local.properties` apontando para o seu SDK (o Android Studio faz isso sozinho):

```
sdk.dir=C\:/Users/<usuario>/AppData/Local/Android/Sdk
```

## Avisos

- Bloquear uma tag é permanente. Grave o conteúdo antes.
- Senha e bloqueio foram pensados para tags NTAG originais; clones podem ignorar ou responder de forma diferente aos comandos.

## Licença

[MIT](LICENSE)
