# AGENTS.md — SLT Desktop Control Remote

Leia `README.md` e `contexto.md` antes de alterar qualquer arquivo deste repositório.

## Visão geral do projeto

**SLT Desktop Control Remote** é uma dupla de aplicativos de controle remoto **exclusivamente em rede local (LAN)** criada pela **Smells Like Tech**:

- **Windows Host (`.exe`)**: `windows/SltDesktopControlRemote.Core` + `windows/SltDesktopControlRemote.Host` (C# / `.NET 10`, WPF + NotifyIcon, publicação única `win-x64` empacotada em instalador Inno Setup com atalho na área de trabalho) + `windows/SltDesktopControlRemote.Tests` (xUnit).
- **Android Client (`.apk`)**: `android/` (Kotlin 2.2, Jetpack Compose, CameraX, ZXing Core, AndroidX Biometric, serviço de sessão em primeiro plano, minSdk 26 / targetSdk 35 / compileSdk 36).

## Regras invioláveis de arquitetura e segurança

1. **Somente rede local (LAN)**: não introduzir servidores de relay na nuvem, telemetria externa ou exposição automática para a internet.
2. **Política de senha de 12 caracteres**: manter validação estrita em ambos os lados (`PasswordPolicy` no C# e no Kotlin): exatamente 12 caracteres, com pelo menos 1 maiúscula (`A-Z`), 1 minúscula (`a-z`), 1 número (`0-9`), 1 caractere especial ASCII imprimível e sem espaços/controle.
3. **Senha nunca entra no QR Code nem em logs**: o payload do QR Code contém apenas `v`, `app`, `name`, `host`, `hosts`, `port`, `sid` e `fp` (impressão digital SHA-256 da chave pública EC P-256 do host). No Windows, senha e chave privada do host só podem ser persistidas com DPAPI `CurrentUser`. No Android, a senha só pode ser persistida após consentimento para login biométrico, cifrada com AES-GCM por chave Android Keystore com `BIOMETRIC_STRONG` obrigatório; nunca em texto puro.
4. **Criptografia obrigatória**: handshake autenticado por `ECDH P-256` + `PBKDF2-HMAC-SHA256` (100.000 iterações) + provas mútuas `HMAC-SHA256` sobre o transcript + canal pós-autenticação cifrado com `AES-256-GCM` e contadores monotônicos (proteção contra replay/MITM).
5. **Rate limiting**: manter o bloqueio temporário após 5 tentativas de senha incorretas (`AuthRateLimiter`).
6. **Compatibilidade cruzada C# ↔ Kotlin**: qualquer alteração em `ProtocolConstants`, labels HKDF (`slt-dcr-c2s-v1`, `slt-dcr-s2c-v1`), labels HMAC (`client-auth-v1`, `server-auth-v1`), cabeçalho binário de vídeo (`15 bytes`) ou mensagens JSON de controle deve ser feita em **ambos** os clientes e validada por testes unitários nos dois lados.
7. **Segredos e binários fora do Git**: nunca commitar `*.jks`, `*.keystore`, `keystore.properties`, `.env`, `*.exe`, `*.apk` ou backups. A assinatura release do Android fica fora do repositório (no host do responsável ou segredos de release).

## Comandos de build e teste

### Windows (.NET 10)
```powershell
dotnet test windows\SltDesktopControlRemote.Tests\SltDesktopControlRemote.Tests.csproj -c Release
dotnet publish windows\SltDesktopControlRemote.Host\SltDesktopControlRemote.Host.csproj -c Release -r win-x64 --self-contained true -o dist\win-x64
powershell -ExecutionPolicy Bypass -File scripts\build_windows_installer.ps1
```

### Android (Gradle + JDK 17)
```powershell
cd android
.\gradlew.bat testDebugUnitTest assembleRelease --no-daemon
```

### Ícones unificados
```powershell
python scripts\generate_icons.py
```

## Publicação e portal

- Os binários oficiais vão na **GitHub Release** com `SHA256SUMS.txt` obrigatório (exigido pelo portal `softwares.smellsliketech.com.br`):
  - `SLT-Desktop-Control-Remote-Windows-<versão>.exe`
  - `SLT-Desktop-Control-Remote-Android-<versão>.apk`
  - `SHA256SUMS.txt`
- Ao atualizar a versão, atualizar `Version`/`FileVersion` no `.csproj`, `versionCode`/`versionName` no `android/app/build.gradle.kts`, gerar release estável com `SHA256SUMS.txt`, conferir no portal `mikerock12/softwares-smells-like-tech` (`/apps/desktop-control-remote/`) e registrar no `AGENTS.md` e `contexto.md`.

## Registro de entregas

- **29/12/2026 — Entrega v1.1.0 (Kimi Code)**: conexão Android movida para serviço em primeiro plano com notificação, Wi-Fi lock e wake lock; login biométrico opcional com AndroidX Biometric + Keystore/AES-GCM; senha e identidade P-256 do host persistidas com DPAPI; instalador Inno Setup com atalho; bandeja/configurações/Sobre/atualização no Windows e Android; HUD autorretrátil em tela cheia. Versões `1.1.0` / Android `versionCode 3`; testes de restauração da identidade e comparação de versões incluídos. Homologação física de biometria e políticas de bateria permanece recomendada.
- **26/12/2026 — Correção v1.0.1 (Antigravity)**: corrigido bug de serialização no cliente Android (`ProtocolConstants.json` com `encodeDefaults = false` omitia o campo `"type": "hello_client"` do `HelloClientMessage`, fazendo o servidor Windows responder `"Mensagem de autenticação inválida."` mesmo com a senha correta). Ativados `encodeDefaults = true` e `explicitNulls = false`, adicionado teste de regressão Kotlin e validada conexão real ponta a ponta C# Windows Host ↔ Kotlin Android Client sobre TCP com ECDH P-256 + PBKDF2 + AES-256-GCM + vídeo cifrado.
- **26/12/2026 — Entrega inicial v1.0.0 (Antigravity)**: criados servidor Windows WPF (`.exe` portátil x64), app Android Compose (`.apk` assinado), protocolo LAN criptografado (ECDH P-256 + PBKDF2 + AES-256-GCM), leitor QR CameraX+ZXing, zoom/tela cheia/rotação, mouse touch direto e trackpad, teclado virtual automático via detecção Win32 Caret + UI Automation + cursor I-Beam, testes automatizados C# e Kotlin, CI GitHub Actions, release `v1.0.0`, página no portal SLT, destaque no perfil GitHub e backup no Google Drive.
