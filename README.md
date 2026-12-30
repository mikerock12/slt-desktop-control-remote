# SLT Desktop Control Remote

Controle o seu PC Windows em tempo real pelo celular Android **na mesma rede Wi-Fi (LAN)** — com leitura de QR Code, senha forte obrigatória de 12 caracteres, criptografia ponta a ponta na rede local, zoom, tela cheia, mouse touch preciso e teclado virtual sob demanda.

Desenvolvido por **Maicon Nunes — Smells Like Tech**.

> Página oficial de downloads no portal: [softwares.smellsliketech.com.br/apps/desktop-control-remote/](https://softwares.smellsliketech.com.br/apps/desktop-control-remote/)

---

## Prévia do Servidor Windows

![Tela do servidor Windows SLT Desktop Control Remote](docs/windows-host-preview.png)

---

## Recursos principais

- **Instalação Windows com atalho**: instalador por usuário, atalho opcional na área de trabalho e desinstalação pelas Configurações do Windows.
- **Pareamento rápido por QR Code**: abra o app no PC, crie uma senha forte de 12 caracteres e escaneie o QR Code no app Android.
- **Senha forte e fixa**: exige exatamente 12 caracteres contendo letras maiúsculas, minúsculas, números e caracteres especiais. A senha e a identidade do host ficam cifradas pelo Windows DPAPI e permanecem as mesmas entre execuções até serem alteradas. A senha **nunca** é embutida no QR Code.
- **Conexão persistente no Android**: serviço em primeiro plano mantém a sessão ativa ao trocar de app ou desligar a tela, com notificação e ação para desconectar.
- **Login com digital**: após o primeiro acesso por senha, o Android oferece biometria forte. A senha fica cifrada com AES-GCM e chave protegida pelo Android Keystore, exigindo autenticação biométrica a cada uso.
- **Verificação automática de portas no Windows**: ao abrir, o servidor verifica portas TCP realmente livres na faixa dedicada `59420–59469`, evita portas de outros apps locais (como o Smells Like Tech AI Hub Studio) e mantém instância única (reabrir o atalho traz a janela da bandeja à frente).
- **Execução na bandeja do Windows**: fechar a janela mantém o servidor ativo por padrão. O ícone da bandeja permite abrir, configurar, consultar atualizações ou sair de verdade; esse comportamento pode ser desativado em **Configurações**.
- **Sobre e atualizações nos dois apps**: informações de versão e da Smells Like Tech, acesso ao portal e verificação sob demanda da release pública mais recente no GitHub.
- **Segurança na rede local**:
  - Troca **ECDH P-256** com par efêmero no cliente, identidade do host protegida por DPAPI e verificação da impressão digital **SHA-256** pelo QR Code (proteção contra MITM).
  - Autenticação mútua por **PBKDF2-HMAC-SHA256** (100.000 iterações) + **HMAC-SHA256**.
  - Tráfego inteiro (vídeo, mouse e teclado) cifrado com **AES-256-GCM** e contadores anti-replay.
  - Bloqueio automático de 30 segundos após 5 tentativas de senha incorretas.
- **Tela em tempo real com zoom, ajustes e tela cheia**:
  - Transmissão fluida com cursor real do Windows (seta, mão, cursor de texto I-Beam) e renderização isolada para evitar travamentos ao girar a tela.
  - Zoom por gesto de pinça até **5x** (ou botões `-` / `100%` / `+`), ajuste **Tela inteira** (padrão, exibe 100% do monitor sem cortes) ou **Preencher**, botão **Maximizar / Tela cheia** imersivo real com suporte a recortes de tela (cutouts), painel **Ajustes da sessão** (qualidade/FPS, exibição, toque/trackpad, orientação e monitores), rotação estável e gerenciamento de **PCs recentes** com exclusão individual ou total.
  - Em tela cheia, a barra superior se retrai automaticamente para **uma única linha fina**; toque nela ou arraste para baixo para abrir. A área da imagem do PC fica abaixo da barra, sem sobreposição.
  - **Botão Girar tela sempre visível**: fixo fora da rolagem horizontal quando a barra está aberta e também presente no canto superior direito quando ela está retraída, alternando entre paisagem e retrato a cada toque.
- **Mouse no touch screen**:
  - **Modo Toque Direto**: toque para clicar exatamente no ponto da tela, toque duplo para duplo clique, toque longo para clique direito (com resposta tátil), rolagem com 2 dedos e modo arrastar para selecionar texto ou mover janelas.
  - **Modo Trackpad**: alterne com 1 toque na barra flutuante para usar a tela do celular como touchpad com aceleração.
- **Teclado virtual manual (nunca abre sozinho)**:
  - O teclado do celular abre **somente** quando você toca no botão de teclado da barra ou no botão semitransparente **Teclado** que aparece perto do cursor/campo de texto no PC (o foco de texto do Windows, via Win32 Caret + UI Automation + cursor I-Beam, apenas exibe esse atalho).
  - Suporte completo a acentos em português (`ç`, `ã`, `é`, `ô`) via injeção Unicode + barra de teclas especiais (`Esc`, `Tab`, `Ctrl`, `Alt`, `Shift`, `Win`, `Copiar`, `Colar`, `Desfazer`, `Alt+Tab`, setas e `Del`).

---

## Como usar

1. Baixe `SLT-Desktop-Control-Remote-Windows-1.1.2.exe` no PC Windows (10 ou 11 x64) e `SLT-Desktop-Control-Remote-Android-1.1.2.apk` no celular Android (8.0+).
2. Execute o instalador Windows e deixe marcada a opção de atalho na área de trabalho.
3. Conecte o PC e o celular na **mesma rede local (Wi-Fi / cabo no mesmo roteador)**.
4. No PC, crie uma senha de **12 caracteres** (maiúsculas, minúsculas, números e especiais) e clique em **Iniciar Servidor e Gerar QR Code**. Nas próximas aberturas, a mesma senha e o servidor serão recuperados automaticamente. *(Se o Firewall do Windows bloquear a conexão local, use o botão **Firewall LAN** no app.)*
5. No celular, toque em **Escanear QR Code do PC**, aponte a câmera para o QR Code na tela do PC e digite a senha de 12 caracteres.
6. Depois do primeiro acesso, ative **Usar digital nos próximos acessos** se quiser entrar sem redigitar a senha.
7. Pronto: controle o computador em tempo real pelo celular, inclusive ao alternar de app ou desligar a tela do celular.

---

## Compilando a partir do código-fonte

### Requisitos
- **Windows Host**: .NET 10 SDK (`win-x64`) + Inno Setup 6 para o instalador
- **Android Client**: JDK 17 + Android SDK (API 36)

### Build e testes Windows
```powershell
dotnet test windows\SltDesktopControlRemote.Tests\SltDesktopControlRemote.Tests.csproj -c Release
dotnet publish windows\SltDesktopControlRemote.Host\SltDesktopControlRemote.Host.csproj -c Release -r win-x64 --self-contained true -o dist\win-x64
powershell -ExecutionPolicy Bypass -File scripts\build_windows_installer.ps1
```

### Build e testes Android
```powershell
cd android
.\gradlew.bat testDebugUnitTest assembleRelease --no-daemon
```

---

## Licença

MIT — © 2026 Maicon Nunes / Smells Like Tech.
