# Música750 Lite — APK offline

## 📱 Só para celular Android — não é programa de PC

**[⬇️ Baixar o APK v1.8](Musica750-Lite-v1.8.apk)** — baixe no celular
Android e instale lá. No computador o APK não instala.

Player de música do JEAN GAME 750, feito para celular fraco: leve,
100% offline, sem login e sem permissão de internet. Ele toca as
músicas que já estão no seu aparelho, sem copiar os arquivos.

Versão Android nativa (Java, sem bibliotecas externas) feita a partir do zip do Grok.
O app original era web (React/TanStack, com servidor/login); esta versão remove
servidor e login e funciona 100% offline, sem permissão de internet.

## Versão 1.8 (code 9)
- **Limpeza automática**: ao abrir o app, voltar para ele, abrir a
  Biblioteca ou tentar tocar, os originais são conferidos em segundo
  plano. Música apagada/movida do celular sai sozinha da biblioteca,
  playlists, recentes, favoritos e fila, sem aviso na tela; a contagem
  atualiza e a reprodução pula para a próxima música válida.
- Erro ambíguo de permissão não remove a música; cópias internas únicas
  guardadas pela migração da v1.7 são preservadas. Nada é copiado.
- Visual e dados preservados; atualiza por cima da v1.7.

## Versão 1.7 (code 8)
- **Sem copiar músicas**: pegar do celular, escolher arquivo e compartilhar
  para o app guardam só o endereço (URI MediaStore/SAF, com permissão
  persistente quando o Android oferece) e tocam o arquivo original.
- **Migração segura das cópias antigas**: procura o original no MediaStore
  e só apaga a cópia interna depois de confirmar tamanho e SHA-256
  idênticos e salvar o endereço original. Sem original igualzinho, a cópia
  fica guardada e marcada; nenhuma música única é apagada.
- Mostra quanto espaço foi liberado e quantas cópias foram mantidas.
- Visual e recursos da v1.6 preservados; atualiza por cima mantendo
  biblioteca, playlists e favoritos. Cópia da v1.6 em
  `releases/Musica750-Lite-v1.6.apk`.

## Versão 1.6 (code 7)
- **Início melhorado**: card principal com contagem de músicas, playlists e
  favoritos; Continuar ouvindo; Tocar tudo, Aleatório, Favoritos e
  Biblioteca; adicionar músicas em card menor.
- **Biblioteca modelo Lite**: título/contagem compactos, busca e abas leves.
- **Perfil** mantido como estava.
- **Cor para escolher**: Branco ou Azul nos Ajustes, salva no aparelho.
- Atualiza por cima mantendo músicas, playlists e favoritos.
- Cópia da v1.5 em `releases/Musica750-Lite-v1.5.apk`.

## Versão 1.5 (code 6)
- Parte 2 das melhorias, nos **Ajustes**: equalizador removido.
- Idiomas **Português**, **English** e **Español** nas telas principais,
  salvos no aparelho.
- Card do app com **Criador: Jean e Muse IA** e descrição de boas-vindas
  do Música750, incluindo os 8 meses de busca e o texto da nova era.
- Atualiza por cima mantendo músicas, playlists e favoritos.
- Cópia da v1.4 em `releases/Musica750-Lite-v1.4.apk`.

## Versão 1.4 (code 5)
- Parte 1 das melhorias, na tela **Tocando**: botões **-10** e **+10**
  segundos, capa e espaços otimizados.
- Removidos da tela Tocando: Aleatório, Repetir, Favoritar,
  Enviar música e Salvar cópia.
- Atualiza por cima mantendo músicas, playlists e favoritos.
- Cópia da v1.3 em `releases/Musica750-Lite-v1.3.apk`.

## Versão 1.3 (code 4)
- Botão **Pegar músicas do celular**: pede a permissão de músicas/arquivos uma
  vez, procura os áudios baixados no aparelho e adiciona só os novos,
  sem duplicar os que já estão na biblioteca.
- Também aparece em **Abrir com / Compartilhar** no Gerenciador de arquivos
  para arquivos de áudio, importando uma ou várias músicas.
- Atualiza por cima da v1.2 mantendo músicas, playlists e favoritos.
- Cópia da v1.2 em `releases/Musica750-Lite-v1.2.apk`.

## Versão 1.2 (code 3)
- Nova capa/ícone do app com o escudo do lobo azul enviado pelo Jean.
- Atualiza por cima da v1.1 mantendo músicas, playlists e favoritos.
- Cópia da v1.1 em `releases/Musica750-Lite-v1.1.apk`.

## Versão 1.1 (code 2)
- **Capas das músicas**: arte embutida no arquivo aparece na Biblioteca, no
  mini-player, na tela Tocando, nos cards de playlist e na notificação.
  Vale também para músicas importadas na v1.0 (lidas dos arquivos copiados).
  Miniaturas amostradas (96/256/384 px, RGB_565) com cache em disco e cache
  de memória limitado a ~1 MB, para manter a RAM baixa.
- **Tocar com a tela apagada**: serviço de reprodução em primeiro plano
  (`PlaybackService`, tipo mediaPlayback) com notificação (anterior,
  play/pause, próxima, fechar), capa, título/artista e MediaSession para
  tela de bloqueio/Bluetooth. Continua tocando em segundo plano e ao fechar
  a tela do app. No Android 13+ pede permissão de notificação; se negar, a
  música continua tocando, só os botões podem não aparecer.
- **Buscar ao digitar** na Biblioteca (sem precisar apertar botão, ignora
  acentos), filtrando músicas e playlists sem fechar o teclado.
- **Enviar música** (menu ⋯ ou tela Tocando): compartilha o arquivo de áudio
  via provider próprio somente-leitura, sem permissão de armazenamento.
- **Salvar cópia no celular**: exporta a música para a pasta que o usuário
  escolher (ACTION_CREATE_DOCUMENT), também sem permissão ampla.
- **Lobby (Início) otimizado**: ações rápidas (Favoritos, Tocar tudo,
  Biblioteca) no topo; listas limitadas (3 recentes, até 6 playlists,
  4 músicas + "ver todas"); contagem das playlists calculada uma vez;
  capas menores e preguiçosas; barra de navegação e mini-player não são
  reconstruídos à toa; progresso só atualiza na tela Tocando.
- Atualiza por cima da v1.0 mantendo músicas, playlists e favoritos
  (mesmo pacote, mesma chave de assinatura, `library.json` compatível).
  Cópia da v1.0 em `releases/Musica750-Lite-v1.0.apk`.

## O que faz
- Importa MP3, WAV e outros áudios do aparelho (seletor de arquivos do Android)
- Guarda o endereço das músicas originais (sem copiar) e salva biblioteca, playlists, favoritos,
  histórico e ajustes no próprio aparelho
- Player com play/pause, anterior/próxima, busca na faixa, volume, aleatório,
  repetir (faixa/tudo), reprodução automática e equalizador graves/agudos
- Playlists Favoritos e Estúdio 750 + criar playlists próprias
- 3 faixas demo geradas no aparelho: Frequência 750, Noite no Estúdio,
  Linha do Tempo
- Telas Início, Biblioteca, Tocando, Perfil e Ajustes; modo escudo no player

## Build
`./build.sh` — usa JDK 17 e Android SDK em `tooling/` (build-tools 34.0.0,
platform android-34), compila com javac + d8, alinha e assina com chave debug.
Saída verificada copiada para `~/workspace/your_files/Musica750-Lite.apk`.

Pacote: `br.jeangame.musica750lite` · versão 1.8 (code 9) · minSdk 23 · targetSdk 34
Permissões: FOREGROUND_SERVICE, FOREGROUND_SERVICE_MEDIA_PLAYBACK,
POST_NOTIFICATIONS, WAKE_LOCK e músicas/arquivos (só ao tocar em
"Pegar músicas do celular"). Sem INTERNET.

## Repositório público
Código e APK do Música750 Lite v1.8 no GitHub público do Jean
(JEAN GAME 750), para qualquer pessoa ver e baixar no celular Android.
Chave de assinatura, senhas, ícones binários, build, tooling e o projeto
web original ficam fora desta cópia.
