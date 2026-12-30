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

- **30/12/2026 — Entrega v1.1.2 (Antigravity)**: correções de estabilidade Android, UX da sessão, gerenciamento de PCs recentes e verificação ativa de portas no Windows. (1) **Prevenção de ANR e travamentos no Android**: `RemoteSessionService` só inicia após autenticação bem-sucedida (`ClientState.Connected`, eliminando corrida `startForegroundService` → `stopService` em falhas rápidas), conversão de `ImageBitmap` movida para `Dispatchers.IO`, envio de controle serializado em fila única (`Channel`) com coalescing de `mm`, e renderização de vídeo isolada em `RemoteVideoCanvas` (evitando recomposição da tela inteira a 24–30 FPS). (2) **Rotação, proporção, Maximizar e Ajustes**: edge-to-edge + `LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES`, `clipToBounds()` no `Canvas`, remoção do reset indevido de `requestedOrientation` ao alternar `fullscreen`, reset automático de zoom/pan ao virar a orientação/aspecto do canvas com debounce de 350 ms; botão **Maximizar** ativa tela cheia imersiva real + retrai barra com banner de feedback; botão **Ajustes** (`Tune`) agora abre o diálogo completo `SessionSettingsDialog` (qualidade/FPS, Tela inteira/Preencher, tela cheia, Toque/Trackpad, orientação, monitor e zoom). (3) **PCs recentes com exclusão**: `RecentTargetsStore` deduplica por `expectedFingerprint` (evitando duplicatas quando a porta muda) e permite excluir PCs individualmente (botão lixeira + confirmação) ou limpar todos; `BiometricCredentialStore.remove` agora remove apenas a credencial do PC escolhido sem apagar os demais. (4) **Verificação ativa de portas no Windows**: novo `PortSelector` verifica portas livres na abertura do app dentro da faixa dedicada `59420–59469`, evita portas de outros apps locais (incluindo Smells Like Tech AI Hub Studio: `8765`, `8766`, `11434`, `11435`, `11437`), usa `ExclusiveAddressUse = true`, e `App.xaml.cs` adiciona proteção de instância única (`Mutex` + `EventWaitHandle`) para reabrir a janela da bandeja em vez de abrir uma segunda instância. Versões `1.1.2` / Android `versionCode 5`. Protocolo inalterado. 22 testes C# e 15 testes Kotlin aprovados; instalador Windows `1.1.2.0` e APK assinado com certificado `d00785b5…d4f8b8d5`.
- **29/12/2026 — Entrega v1.1.1 (Kimi Code)**: UX da sessão Android conforme pedido do usuário. (1) Barra retraída virou somente uma linha visual de 2 dp (faixa de toque reservada acima da imagem), reabrindo por toque ou arraste; retração automática ocorre só uma vez (5 s) e barra aberta manualmente não se fecha sozinha. (2) Botão Girar tela fixo fora da rolagem horizontal na barra aberta e também visível no canto superior direito quando retraído; alterna explicitamente `SENSOR_LANDSCAPE`/`SENSOR_PORTRAIT`. (3) Teclado virtual nunca abre sozinho (removido coletor `textFocusEvents → openSoftKeyboard`; `RemoteImeEditText` não focável fora de sessão explícita de IME; `BackHandler`/saída fecham e liberam foco); abre só no botão da barra ou no botão semitransparente `Teclado` ao lado do cursor quando `textFocused`. (4) Ajuste de tela via `RemoteViewport.kt` (`computeRemoteDisplayRect`): modo padrão **Tela inteira** (fit 100% sem corte) e opção **Preencher**, com viewport abaixo da barra e acima do IME (`imePadding`), sem barra cobrindo a imagem; `HomeScreen` usa `BuildConfig.VERSION_NAME` e texto de teclado manual. Versões `1.1.1` / Android `versionCode 4`. Protocolo inalterado. 20 testes C# e 12 testes Kotlin (`RemoteViewportTest` novo) aprovados; instalador Inno 1.1.1 e APK assinado com certificado `d00785b5…d4f8b8d5`; 18/18 verificações E2E aprovadas no Android 16 emulado contra host Windows real (rotação real `0↔90`, linha 5 px, sem abertura automática em ciclos de foco, digitação `txt`/`ENTER` chegando ao host, fit por pixels). Entrega publicada: PR #4 mesclado em `a1a42b1` com CI aprovada no PR (`52487949198`) e na `main` (`52488491802`), release estável `v1.1.1` com os 3 arquivos e hashes conferidos; portal atualizado pelo PR #196 (`mikerock12/softwares-smells-like-tech`, merge `c637cb7`, Worker `4c00acdc-e9ed-4f8d-ba82-1bc5706cc202`) e conferido em produção (CI do portal bloqueada por cobrança da conta sem executar passos; `npm run verify` local 81/81, build, dry-run e deploy real verificados); backups gravados e restaurados a partir de `G:\Meu Drive\Backups\...` nas pastas `2026-12-29 — v1.1.1` e `2026-12-29 — SLT Desktop Control Remote 1.1.1 no portal`, com presença confirmada na nuvem do Drive e cinco submódulos preservados. Homologação física recomendada.
- **29/12/2026 — Entrega v1.1.0 (Kimi Code)**: conexão Android movida para serviço em primeiro plano com notificação, Wi-Fi lock e wake lock; login biométrico opcional com AndroidX Biometric + Keystore/AES-GCM; senha e identidade P-256 do host persistidas com DPAPI; instalador Inno Setup com atalho; bandeja/configurações/Sobre/atualização no Windows e Android; HUD autorretrátil em tela cheia. Versões `1.1.0` / Android `versionCode 3`; testes de restauração da identidade e comparação de versões incluídos. Homologação física de biometria e políticas de bateria permanece recomendada.
- **26/12/2026 — Correção v1.0.1 (Antigravity)**: corrigido bug de serialização no cliente Android (`ProtocolConstants.json` com `encodeDefaults = false` omitia o campo `"type": "hello_client"` do `HelloClientMessage`, fazendo o servidor Windows responder `"Mensagem de autenticação inválida."` mesmo com a senha correta). Ativados `encodeDefaults = true` e `explicitNulls = false`, adicionado teste de regressão Kotlin e validada conexão real ponta a ponta C# Windows Host ↔ Kotlin Android Client sobre TCP com ECDH P-256 + PBKDF2 + AES-256-GCM + vídeo cifrado.
- **26/12/2026 — Entrega inicial v1.0.0 (Antigravity)**: criados servidor Windows WPF (`.exe` portátil x64), app Android Compose (`.apk` assinado), protocolo LAN criptografado (ECDH P-256 + PBKDF2 + AES-256-GCM), leitor QR CameraX+ZXing, zoom/tela cheia/rotação, mouse touch direto e trackpad, teclado virtual automático via detecção Win32 Caret + UI Automation + cursor I-Beam, testes automatizados C# e Kotlin, CI GitHub Actions, release `v1.0.0`, página no portal SLT, destaque no perfil GitHub e backup no Google Drive.
