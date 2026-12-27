# Contexto do Projeto — SLT Desktop Control Remote

## Resumo atual (26/12/2026 — v1.0.1)

- **Correção v1.0.1**: resolvido erro `"Mensagem de autenticação inválida."` no celular ao conectar com senha correta — `kotlinx.serialization` omitia `"type": "hello_client"` quando `encodeDefaults = false`. Corrigido para `encodeDefaults = true` + `explicitNulls = false`, com teste de regressão e validação real de handshake/ECDH/AES-GCM C# Host ↔ Kotlin Client.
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
  1. Servidor envia `hello_server` com chave pública EC P-256 (`hostPubKey`), `nonceS` (32 B), `salt` (16 B), `iterations` (100.000) e lista de monitores.
  2. Celular confere `SHA-256(hostPubKey) == fp` do QR Code (bloqueia MITM na LAN).
  3. Celular gera par EC P-256 efêmero, `nonceC` (32 B), deriva `pwKey = PBKDF2-HMAC-SHA256(senha, salt, 100000, 32)` e envia prova `HMAC-SHA256(pwKey, "client-auth-v1" || transcript)`.
  4. Servidor valida em tempo constante (`FixedTimeEquals`), aplica rate limit (5 falhas → bloqueio de 30 s) e devolve `auth_ok` com prova mútua do servidor (`server-auth-v1`).
  5. Ambos derivam chaves direcionais (`slt-dcr-c2s-v1` / `slt-dcr-s2c-v1`) via HKDF-SHA256 sobre o segredo compartilhado ECDH e ativam **AES-256-GCM** com nonce de 12 bytes (`prefixo 4B + contador 8B BE`) estritamente monotônico em todos os quadros de vídeo e controle.
- **Vídeo em tempo real (`0x01`)**: cabeçalho binário de 15 bytes (resolução da tela, resolução da imagem, posição normalizada do cursor, flags de foco de texto/visibilidade do cursor e ID do monitor) + payload JPEG capturado com `BitBlt` e cursor real do Windows desenhado via `DrawIconEx`.
- **Controle e entrada (`0x02`)**: JSON UTF-8 cifrado com coordenadas normalizadas `[0.0, 1.0]` (independentes de DPI e zoom): movimento (`mm`), pressionar/soltar (`md`/`mu`), clique simples/duplo/direito (`mc`), rolagem vertical/horizontal (`ms`), texto Unicode (`txt` com suporte completo a acentos PT-BR via `KEYEVENTF_UNICODE`), teclas especiais (`key`), atalhos (`combo`), configuração de qualidade/FPS/monitor (`cfg`), foco de campo de texto (`focus`) e `ping`/`pong`.

### 2. Detecção automática de campos de digitação (Windows → Android)
- `WindowsTextFocusDetector` combina três sinais em ordem:
  1. Win32 `GetGUIThreadInfo` (`hwndCaret` / `GUI_CARETBLINKING`) para campos nativos, bloco de notas e terminais;
  2. Windows UI Automation (`AutomationElement.FocusedElement`: `Edit`, `Document` editável, `ComboBox` editável com `ValuePattern` não somente-leitura) para navegadores, Electron, WPF e Office;
  3. Fallback pelo cursor ativo `IDC_IBEAM` (`GetCursorInfo`).
- Quando um clique ou mudança de foco entra em campo editável, o host envia `{ "t": "focus", "editable": true }` e o Android aciona automaticamente `InputMethodManager.showSoftInput` no `RemoteImeEditText` oculto, abrindo o teclado virtual e a barra de teclas especiais (`Esc`, `Tab`, `Ctrl`, `Alt`, `Shift`, `Win`, `Copiar`, `Colar`, `Desfazer`, `Alt+Tab`, setas, `Del`, `Enter`).

### 3. Mapa de arquivos principais
- `windows/SltDesktopControlRemote.Core/` — Política de senha, criptografia ECDH/PBKDF2/AES-GCM, codec de frames, rate limiter, descoberta de IP LAN e `RemoteHostServer`.
- `windows/SltDesktopControlRemote.Host/` — Aplicativo WPF dark/laranja com geração de QR Code (`QRCoder`), captura de tela + cursor (`WindowsScreenCapturer`), injeção Win32 `SendInput` (`WindowsInputInjector`), detector de foco (`WindowsTextFocusDetector`) e botão de regra de Firewall LAN.
- `windows/SltDesktopControlRemote.Tests/` — Suíte xUnit cobrindo política de senha, ECDH/AES-GCM, replay protection, rate limit, QR sem senha e sessão TCP ponta a ponta.
- `android/app/src/main/java/br/com/smellsliketech/desktopcontrolremote/` — Cliente Android Compose:
  - `protocol/` (`PasswordPolicy.kt`, `SessionCrypto.kt`, `ProtocolModels.kt`, `RemoteClient.kt`)
  - `ui/` (`Theme.kt`, `HomeScreen.kt`, `QrScannerScreen.kt`, `RemoteControlScreen.kt`)
  - `MainActivity.kt`
- `android/app/src/test/.../ProtocolCryptoTest.kt` — Testes unitários Kotlin do protocolo e criptografia.
- `scripts/generate_icons.py` — Gera os ícones unificados Windows (`.ico`/`.png`) e Android (`mipmap-*` + adaptive foreground).

## Assinatura Android
- Keystore de release mantido **fora do repositório** em `C:\Users\Maicon\.slt-keys\slt-desktop-control-remote.jks` (referenciado por `android/keystore.properties`, ignorado pelo `.gitignore`).
- Nunca commitar o keystore nem senhas no Git.

## Limites conhecidos e próximos passos sugeridos
- **Homologação física Wi-Fi**: a captura de tela Windows, testes unitários C# e Kotlin, sessão TCP cifrada local e execução do APK no emulador Android são validados localmente; validação com celular físico na câmera real (foco/iluminação em telas diversas) e desempenho em redes Wi-Fi congestionadas seguem recomendadas em uso real.
- **Melhorias futuras possíveis**:
  - Aceleração de captura via DXGI Desktop Duplication (reduz uso de CPU em 60 FPS e suporta janelas com aceleração de hardware protegidas quando permitido);
  - Codec de vídeo H.264/HEVC por hardware (`MediaFoundation` → `MediaCodec`) para ainda menor largura de banda em Wi-Fi 2.4 GHz;
  - Transferência de área de transferência (clipboard bidirecional) e envio de áudio do PC para o celular;
  - Execução opcional como serviço Windows para suportar telas UAC / tela de bloqueio.
