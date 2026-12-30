# Contexto do Projeto — SLT Desktop Control Remote

## Resumo atual (30/12/2026 — v1.1.2)

- **Estabilidade Android (fim do ANR / travamento ao girar — v1.1.2)**: `RemoteSessionService` só inicia depois que a conexão entra em `ClientState.Connected` (eliminando corrida de foreground service em erros rápidos), `ImageBitmap` é preparado na thread IO, eventos de controle usam fila serializada (`Channel`) com coalescing de movimentos de mouse (`mm`), e o vídeo é desenhado em `RemoteVideoCanvas` isolado com `.clipToBounds()` para não recompor a UI inteira a 24–30 FPS.
- **Rotação, Maximizar e Ajustes da sessão (v1.1.2)**: `MainActivity` ativa edge-to-edge + `LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES`; alternar `fullscreen` não reseta mais `requestedOrientation`; zoom/pan redefinem automaticamente na troca de orientação/aspecto do canvas com debounce de 350 ms; botão **Maximizar** alterna tela cheia imersiva real com retração da barra e banner de confirmação; botão **Ajustes (`Tune`)** abre `SessionSettingsDialog` completo (qualidade/FPS, Tela inteira/Preencher, tela cheia, Toque/Trackpad, orientação, monitor e zoom).
- **Exclusão de PCs recentes (v1.1.2)**: `HomeScreen` oferece botão de lixeira com confirmação por PC recente e opção **Limpar todos**; `RecentTargetsStore` deduplica registros pelo `expectedFingerprint` (evitando duplicatas quando a porta muda) e `BiometricCredentialStore.remove` apaga apenas a credencial daquele PC, preservando as demais.
- **Verificação ativa de portas e instância única no Windows (v1.1.2)**: `PortSelector` verifica portas realmente disponíveis sempre que o app abre (priorizando a faixa dedicada `59420–59469` e evitando portas de outros apps como Smells Like Tech AI Hub Studio `8765`, `8766`, `11434`, `11435`, `11437`), usa `ExclusiveAddressUse = true` e `App.xaml.cs` garante instância única (`Mutex` + `EventWaitHandle` trazendo a janela da bandeja à frente).
- **Sessão Android persistente**: `RemoteSessionService` mantém o cliente ativo em primeiro plano ao alternar apps ou desligar a tela, com notificação, ação de desconexão, Wi-Fi lock e wake lock durante a sessão.
- **Biometria opcional**: após acesso manual bem-sucedido, o app oferece login com `BIOMETRIC_STRONG`. A senha é cifrada com AES-GCM e chave Android Keystore que exige autenticação a cada uso; alterações de biometria invalidam a credencial.
- **Windows instalável e persistente**: instalador Inno Setup por usuário com atalho na área de trabalho; senha e identidade P-256 do host protegidas por DPAPI `CurrentUser`, mantendo senha e impressão digital estáveis entre execuções. O servidor inicia automaticamente com a senha recuperada.
- **Bandeja e configurações**: fechar a janela mantém o servidor ativo por padrão; o menu contextual da bandeja oferece Abrir, Configurações, Sobre e Sair. Uma configuração permite encerrar diretamente ao fechar.
- **Sobre e atualização nos dois apps**: versão, empresa, portal e consulta sob demanda à release pública mais recente no GitHub.
- **HUD Android em tela cheia (v1.1.1)**: a barra retrai automaticamente uma única vez (5 s após entrar na sessão) ou pelo botão Retrair, virando **uma única linha visual de 2 dp** dentro de uma faixa preta reservada de 32 dp acima da imagem do PC. Toque simples na linha ou arraste de cima para baixo reabre; se o usuário abrir a barra manualmente, ela não fecha sozinha (retração só pelo botão Retrair).
- **Botão Girar tela sempre visível (v1.1.1)**: fica fixo fora da rolagem horizontal quando a barra está aberta e também presente em botão circular semitransparente no canto superior direito quando a barra está retraída. Alterna explicitamente `SCREEN_ORIENTATION_SENSOR_LANDSCAPE` ↔ `SCREEN_ORIENTATION_SENSOR_PORTRAIT` (antes alternava `SENSOR_LANDSCAPE` ↔ `UNSPECIFIED`, que nem sempre girava).
- **Tela do PC inteira e sem sobreposição (v1.1.1)**: `computeRemoteDisplayRect` (`ui/RemoteViewport.kt`) calcula o retângulo exibido dentro do viewport disponível abaixo da barra e acima do IME. O modo padrão **Tela inteira** (fit proporcional) mostra 100% do monitor sem corte; chip **Tela inteira** / **Preencher** alterna para recorte de preenchimento. Rotação e troca de monitor redefinem zoom/pan para 1x/0. A barra nunca fica sobre a imagem.
- **Teclado Android somente manual (v1.1.1)**: nunca abre sozinho ao clicar em campos ou mudar de página no PC. Abre só por toque explícito no botão `Teclado virtual` da barra, no botão semitransparente **Teclado** exibido perto do cursor quando `frame.textFocused` é verdadeiro, ou em campos de senha/IP que o próprio usuário focar no app.
- **Correção anterior v1.0.1**: resolvido erro `"Mensagem de autenticação inválida."` no celular ao conectar com senha correta — `kotlinx.serialization` omitia `"type": "hello_client"` quando `encodeDefaults = false`. Corrigido para `encodeDefaults = true` + `explicitNulls = false`, com teste de regressão e validação real de handshake/ECDH/AES-GCM C# Host ↔ Kotlin Client.
- **Nome oficial**: SLT Desktop Control Remote
- **Repositório público**: `https://github.com/mikerock12/slt-desktop-control-remote`
- **Pasta local canônica**: `D:\PROJETOS\SLT-Desktop-Control-Remote`
- **Portal Smells Like Tech**: `https://softwares.smellsliketech.com.br/apps/desktop-control-remote/`
- **Escopo de rede**: exclusivo para **rede local (LAN / mesmo Wi-Fi)**, sem servidor intermediário na nuvem.

## Arquitetura técnica

### 1. Protocolo `SLT-DCR-v1` (TCP porta padrão `59420`)
- **Descoberta / Pareamento**: o executável Windows gera um QR Code (nível de correção `Q`) com JSON contendo `v`, `app` (`slt-desktop-control-remote`), `name`, `host`, `hosts`, `port`, `sid` e `fp` (SHA-256 da chave pública EC P-256 SPKI do servidor). A senha **nunca** vai no QR Code.
- **Política de senha**: exatamente 12 caracteres, exigindo maiúscula, minúscula, dígito, caractere especial ASCII e ausência de espaços.
- **Handshake e criptografia**:
  1. Servidor envia `hello_server` com chave pública EC P-256 (`hostPubKey`), `nonceS` (32 B), `salt` (16 B), `iterations` (100.000) e lista de monitores. A chave privada P-256 do host é reutilizada entre execuções e protegida por DPAPI; o cliente continua gerando par P-256 efêmero e nonces novos por sessão.
  2. Celular confere `SHA-256(hostPubKey) == fp` do QR Code (bloqueia MITM na LAN).
  3. Celular gera par EC P-256 efêmero, `nonceC` (32 B), deriva `pwKey = PBKDF2-HMAC-SHA256(senha, salt, 100000, 32)` e envia prova `HMAC-SHA256(pwKey, "client-auth-v1" || transcript)`.
  4. Servidor valida em tempo constante (`FixedTimeEquals`), aplica rate limit (5 falhas → bloqueio de 30 s) e devolve `auth_ok` com prova mútua do servidor (`server-auth-v1`).
  5. Ambos derivam chaves direcionais (`slt-dcr-c2s-v1` / `slt-dcr-s2c-v1`) via HKDF-SHA256 sobre o segredo compartilhado ECDH e ativam **AES-256-GCM** com nonce de 12 bytes (`prefixo 4B + contador 8B BE`) estritamente monotônico em todos os quadros de vídeo e controle.
- **Vídeo em tempo real (`0x01`)**: cabeçalho binário de 15 bytes (resolução da tela, resolução da imagem, posição normalizada do cursor, flags de foco de texto/visibilidade do cursor e ID do monitor) + payload JPEG capturado com `BitBlt` e cursor real do Windows desenhado via `DrawIconEx`.
- **Controle e entrada (`0x02`)**: JSON UTF-8 cifrado com coordenadas normalizadas `[0.0, 1.0]` (independentes de DPI e zoom): movimento (`mm`), pressionar/soltar (`md`/`mu`), clique simples/duplo/direito (`mc`), rolagem vertical/horizontal (`ms`), texto Unicode (`txt` com suporte completo a acentos PT-BR via `KEYEVENTF_UNICODE`), teclas especiais (`key`), atalhos (`combo`), configuração de qualidade/FPS/monitor (`cfg`), foco de campo de texto (`focus`) e `ping`/`pong`.

### 2. Detecção de campos de digitação (Windows → Android) e teclado manual
- `WindowsTextFocusDetector` combina três sinais em ordem:
  1. Win32 `GetGUIThreadInfo` (`hwndCaret` / `GUI_CARETBLINKING`) para campos nativos, bloco de notas e terminais;
  2. Windows UI Automation (`AutomationElement.FocusedElement`: `Edit`, `Document` editável, `ComboBox` editável com `ValuePattern` não somente-leitura) para navegadores, Electron, WPF e Office;
  3. Fallback pelo cursor ativo `IDC_IBEAM` (`GetCursorInfo`).
- O host continua enviando `{ "t": "focus", "editable": ... }` e a flag `VideoFlagTextFocused` no cabeçalho de vídeo (protocolo inalterado). No Android, `FrameSnapshot.textFocused` vem da flag do quadro de vídeo.
- **O Android nunca chama `openSoftKeyboard()`/`showSoftInput` a partir de eventos do host.** Quando `textFocused == true` e `showKeyboardBar == false`, renderiza apenas o botão semitransparente (`alpha = 0.56f`) **Teclado** perto da posição do cursor (`rect.left + cursorXNorm * rect.width`, limitado às bordas do viewport).
- O teclado e a barra de teclas especiais (`Esc`, `Tab`, `Ctrl`, `Alt`, `Shift`, `Win`, `Copiar`, `Colar`, `Desfazer`, `Alt+Tab`, setas, `Del`, `Enter`, `Fechar ✕`) abrem **somente** por clique explícito no botão da barra ou no botão semitransparente perto do campo.
- `RemoteImeEditText` mantém `isFocusable = false` e `isFocusableInTouchMode = false` por padrão e após qualquer fechamento; `openSoftKeyboard()` habilita foco, chama `requestFocus()` e `showSoftInput(SHOW_IMPLICIT)`. `closeSoftKeyboard()` chama `hideSoftInputFromWindow`, limpa foco e volta a desabilitar foco. `BackHandler` fecha o teclado quando aberto, `DisposableEffect` fecha ao sair da sessão e uma coroutine de sincronização reage ao IME escondido externamente, evitando que o teclado reabra sozinho em outra tela.

### 3. Mapa de arquivos principais
- `windows/SltDesktopControlRemote.Core/` — Política de senha, criptografia ECDH/PBKDF2/AES-GCM, codec de frames, rate limiter, descoberta de IP LAN e `RemoteHostServer`.
- `windows/SltDesktopControlRemote.Host/` — Aplicativo WPF dark/laranja com geração de QR Code (`QRCoder`), captura de tela + cursor (`WindowsScreenCapturer`), injeção Win32 `SendInput` (`WindowsInputInjector`), detector de foco (`WindowsTextFocusDetector`) e botão de regra de Firewall LAN. Inclui `HostSettings` (DPAPI), `TrayIconManager`, janelas Configurações/Sobre e `AppUpdateChecker`.
- `windows/SltDesktopControlRemote.Installer.iss` + `scripts/build_windows_installer.ps1` — Instalador Inno Setup por usuário com atalho na área de trabalho e desinstalador.
- `windows/SltDesktopControlRemote.Tests/` — Suíte xUnit cobrindo política de senha, ECDH/AES-GCM, replay protection, rate limit, QR sem senha e sessão TCP ponta a ponta.
- `android/app/src/main/java/br/com/smellsliketech/desktopcontrolremote/` — Cliente Android Compose:
  - `protocol/` (`PasswordPolicy.kt`, `SessionCrypto.kt`, `ProtocolModels.kt`, `RemoteClient.kt`)
  - `ui/` (`Theme.kt`, `HomeScreen.kt`, `QrScannerScreen.kt`, `RemoteControlScreen.kt`, `RemoteViewport.kt`)
  - `MainActivity.kt`, `RemoteSessionService.kt` (sessão em primeiro plano), `BiometricCredentialStore.kt` (Keystore/AES-GCM), `AppUpdateChecker.kt`
  - `ui/AboutDialog.kt` (versão, empresa, portal e atualização)
- `android/app/src/test/.../ProtocolCryptoTest.kt`, `AppUpdateCheckerTest.kt` e `RemoteViewportTest.kt` — Testes unitários Kotlin do protocolo, criptografia, comparação de versões e geometria/rotação do viewport.
- `scripts/generate_icons.py` — Gera os ícones unificados Windows (`.ico`/`.png`) e Android (`mipmap-*` + adaptive foreground).

## Validação local da v1.1.2
- **22 testes C#** (2 novos em `CoreProtocolTests` cobrindo `PortSelector`, portas reservadas do AI Hub Studio, porta ocupada real com `TcpListener` e retorno de porta efêmera antiga para a faixa `59420–59469`) e **15 testes Kotlin** (3 novos em `RecentTargetsTest` e `RemoteViewportTest` cobrindo deduplicação por fingerprint, remoção individual/preservação de biometria compartilhada, fallback de aspecto e clamp de pan) aprovados. Protocolo inalterado.
- **Builds release**: instalador Inno Setup `SLT-Desktop-Control-Remote-Windows-1.1.2.exe` (`FileVersion 1.1.2.0`) e `SLT-Desktop-Control-Remote-Android-1.1.2.apk` (`versionCode 5`, `versionName 1.1.2`) compilados e verificados com `apksigner` (certificado SHA-256 `d00785b55b9a324cd7e24c2b102b8b9c511bc35271126ad0aebca741d4f8b8d5`, idêntico às versões anteriores).

## Validação local da v1.1.1
- **20 testes C#** e **12 testes Kotlin** aprovados (5 novos em `RemoteViewportTest` para fit em ultrawide/retrato, zoom/pan limitado, preencher e rotação explícita). As regras C# de protocolo não mudaram.
- **Builds release**: instalador Inno Setup `SLT-Desktop-Control-Remote-Windows-1.1.1.exe` (`FileVersion 1.1.1.0`) e `SLT-Desktop-Control-Remote-Android-1.1.1.apk` (`versionCode 4`, `versionName 1.1.1`) compilados. Certificado SHA-256 do APK: `d00785b55b9a324cd7e24c2b102b8b9c511bc35271126ad0aebca741d4f8b8d5` (idêntico às v1.0.1 e v1.1.0; atualização por cima permitida). `HomeScreen` passa a ler a versão de `BuildConfig.VERSION_NAME` (sem versão fixa no texto).
- **E2E real no Android 16 emulado (`Converter_Android16`) + Host Windows C# real**: 18/18 verificações automatizadas aprovadas (UI Automator, `dumpsys window`, `dumpsys input_method`, análise de pixels com Pillow e log de entrada injetada em buffer seguro sem clicar na área de trabalho do usuário):
  - Home abre sem teclado; conexão manual em `127.0.0.1` via `adb reverse` autentica e renderiza tela real do PC.
  - Girar com barra aberta muda rotação real do display (`ROTATION_0` → `ROTATION_90`); Girar fixo aparece sem rolagem; retração deixa linha visual de **5 px** (2 dp) e Girar ainda visível; Girar com barra retraída também gira (`90` → `0`); tocar na linha reabre.
  - Sem foco de texto não há botão flutuante; com `editable=true` aparece botão semitransparente **Teclado** sem abrir IME; 3 ciclos de foco/liga-desliga não abrem IME; clicar no botão semitransparente abre IME + barra especial; digitação envia `txt O`, `txt l`, `txt a` e `key ENTER` cifrados até o host; **Fechar** fecha tudo; tocar no PC com foco ativo continua sem abrir teclado; botão da barra abre/fecha normalmente.
  - Ajuste por pixels confirmou tela inteira do PC do topo (abaixo da faixa da barra: `y≈159` expandida, `y≈84` retraída) até a base da tela (`y≈1078..1079` de 1080) em paisagem, e 100% da largura sem corte em retrato (`x=0..1074`).
  - Emulador e host auxiliar foram encerrados após os testes e configurações globais do AVD compartilhado restauradas.
- Validação física em aparelho real (toque do usuário, giro com sensor, IME específico do fabricante e Wi-Fi) continua recomendada.

## Publicação e entrega final da v1.1.1 (29/12/2026)
- **App GitHub**: PR [#4](https://github.com/mikerock12/slt-desktop-control-remote/pull/4) (commit `668c266`) mesclado na `main` por merge `a1a42b1e464f995f889bd6e470869ec62634684d`. CI `CI — Windows & Android` aprovada no PR (run `52487949198`, Windows e Android) e na `main` (run `52488491802`).
- **Release estável**: [`v1.1.1`](https://github.com/mikerock12/slt-desktop-control-remote/releases/tag/v1.1.1), `draft=false`, `prerelease=false`, `--latest`, alvo `a1a42b1e464f995f889bd6e470869ec62634684d`. Binários reconstruídos do commit de merge e digests conferidos contra os metadados remotos do GitHub:
  - `SLT-Desktop-Control-Remote-Windows-1.1.1.exe` — 70.402.166 B, SHA-256 `356438e8b7ff8d14c1ab1ca24744bab0b3a4c799c264ee8ced99abc3c9650eb4`
  - `SLT-Desktop-Control-Remote-Android-1.1.1.apk` — 13.206.441 B, SHA-256 `f3837c8cc7bda96ae2b862a704c27e28eaf8703e102965853b8097bc7b3021d1`
  - `SHA256SUMS.txt` — 224 B, SHA-256 `6464af661869c4d56812a8a826aaf7472b92639a329919824d356cb3363b46f0`
- **Portal** (`mikerock12/softwares-smells-like-tech`): PR [#196](https://github.com/mikerock12/softwares-smells-like-tech/pull/196) mesclado em `c637cb7` e publicado via `npm run deploy` no Worker `slt-softwares` versão `4c00acdc-e9ed-4f8d-ba82-1bc5706cc202` (upload de apenas 2 assets estáticos: `/apps/desktop-control-remote/index.html` e `/catalog.json`). A CI hospedada do portal não iniciou por cobrança da conta (anotação oficial: `"The job was not started because recent account payments have failed or your spending limit needs to be increased..."`, zero passos), repetindo bloqueio anterior do repositório; aprovada localmente com `npm run verify` (**81/81 testes**, build 13 apps + 4 games, dry-run) e deploy real.
  - Produção conferida: página renderizada em `https://softwares.smellsliketech.com.br/apps/desktop-control-remote/` mostrando `v1.1.1`, novos textos, nomes e hashes; `/api/releases/desktop-control-remote-windows` e `-android` devolvendo `v1.1.1` com tamanho e SHA-256 exatos; `/download/*` respondendo `302` para URLs oficiais exatas e `HEAD` seguindo redirecionamentos com `200` e `Content-Length` igual ao release; `/media/desktop-control-remote.png` `200`; `/server/download` `401`. Os cinco submódulos/gitlinks foram preservados (o PR #195, de outra frente `slt-gestao-plus`, permaneceu intocado).
- **Google Drive (Backups)**: gravados via volume `G:\Meu Drive` (Google Drive para Desktop ativo) nas pastas:
  - `G:\Meu Drive\Backups\SLT Desktop Control Remote\2026-12-29 — v1.1.1` — 8 arquivos (EXE, APK, `SHA256SUMS.txt`, `distribuiveis.zip`, `fontes.zip`, `historico.bundle`, `LEIA-ME.txt`, `manifest.json`).
  - `G:\Meu Drive\Backups\Smells Like Tech - Site\2026-12-29 — SLT Desktop Control Remote 1.1.1 no portal` — 5 arquivos (`fontes.zip`, `historico.bundle`, `site-gerado.zip`, `LEIA-ME.txt`, `manifest.json`).
  - Verificação: SHA-256 de cada arquivo recalculado em `G:`; bundles clonados a partir dos arquivos em `G:` com `git fsck --full` íntegro e checkout do commit exato (`a1a42b1` e `c637cb7`); 83 arquivos do app e 216 do portal comparados byte a byte com os blobs Git, com os 5 gitlinks de submódulo idênticos. Presença na **nuvem** do Drive confirmada por consulta web autenticada (EXE, APK, `SHA256SUMS.txt`, `LEIA-ME.txt`, `manifest.json`, `fontes.zip`, `distribuiveis.zip`, `site-gerado.zip` e ambos os `historico.bundle` localizados nas duas novas pastas). Recibo local em `.work/backup-receipt-2026-12-29-v1111.json` (pasta ignorada pelo Git). O staging temporário de 438 MB foi apagado.
- **Limpeza do ambiente**: emulador e processo `LiveHost` encerrados (zero processos `emulator`/`qemu`/`LiveHost` restantes), configurações globais do AVD compartilhado restauradas (`animator_duration_scale=1`, `hide_error_dialogs=0` confirmados antes de desligamento gracioso `reboot -p`). `README.md`, `AGENTS.md` e `contexto.md` versionados.

## Assinatura Android
- Keystore de release mantido **fora do repositório** em `C:\Users\Maicon\.slt-keys\slt-desktop-control-remote.jks` (referenciado por `android/keystore.properties`, ignorado pelo `.gitignore`).
- Nunca commitar o keystore nem senhas no Git.

## Limites conhecidos e próximos passos sugeridos
- **Homologação física Wi-Fi e biometria**: a captura de tela Windows, testes unitários C# e Kotlin e sessão TCP cifrada local são validados localmente; validação com celular físico na câmera real, digital, políticas de bateria do fabricante, suspensão prolongada e desempenho em redes Wi-Fi congestionadas seguem recomendadas em uso real.
- **Melhorias futuras possíveis**:
  - Aceleração de captura via DXGI Desktop Duplication (reduz uso de CPU em 60 FPS e suporta janelas com aceleração de hardware protegidas quando permitido);
  - Codec de vídeo H.264/HEVC por hardware (`MediaFoundation` → `MediaCodec`) para ainda menor largura de banda em Wi-Fi 2.4 GHz;
  - Transferência de área de transferência (clipboard bidirecional) e envio de áudio do PC para o celular;
  - Execução opcional como serviço Windows para suportar telas UAC / tela de bloqueio.
