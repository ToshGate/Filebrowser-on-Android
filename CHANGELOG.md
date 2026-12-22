# Changelog

## 1.3.0 — 2026-12-22

Primeira release desde a 1.0.0: inclui também as alterações das versões 1.1.0 e 1.2.0,
que não foram publicadas.

### Adicionado
- Selecção múltipla: um toque longo num ficheiro ou pasta inicia a selecção, e cada
  toque seguinte marca ou desmarca outro item.
- Com vários itens seleccionados: descarregar, descarregar como um único ZIP, copiar,
  mover e apagar de uma vez.
- Ao copiar ou mover vários itens, os nomes que já existem no destino são resolvidos
  numa única pergunta (substituir todos, manter os dois ou ignorar).

### Alterado
- O toque longo deixou de abrir o menu do item; o menu continua no botão ⋮.
- O APK passa a ser assinado com outra chave. Quem tem a 1.0.0 instalada tem de a
  desinstalar antes de instalar esta versão.

### Removido
- Código duplicado que tinha ficado no repositório com o nome de pacote antigo
  (`com.example.filebrowser`).

## 1.2.0 — 2026-11-25 (não publicada)

### Adicionado
- Copiar e mover ficheiros e pastas para outra pasta do mesmo servidor, com um
  selector de destino que permite criar pastas pelo caminho.
- Se o destino já tiver um item com o mesmo nome, a app pergunta se deve substituí-lo
  ou manter os dois (o novo fica com "(1)" no nome).

## 1.1.0 — 2026-11-25 (não publicada)

### Adicionado
- Vários servidores: a app guarda o endereço, o utilizador e a palavra-passe (cifrada)
  de cada servidor, e muda-se entre eles pelo menu, sem voltar a escrever nada.
- Cada servidor tem a sua sessão: as transferências em curso continuam no servidor
  certo mesmo depois de mudar para outro.
- Suporte para servidores `http://` (ex.: na rede local), com aviso de que a ligação
  não é cifrada. Endereços sem `http://` nem `https://` assumem `https://`.
- Bloqueio da app com impressão digital, rosto ou o PIN do telemóvel, ao abrir e ao
  voltar depois de um minuto fora. As transferências continuam com a app bloqueada.

### Alterado
- Mensagens de erro mais claras quando o servidor não responde, o endereço está
  errado ou não é um servidor File Browser.
- Os dados da versão 1.0 (servidor, sessão e transferências) passam automaticamente
  para o novo formato.

## 1.0.0 — 2026-10-01

Primeira versão pública.

### Adicionado
- Login em servidores File Browser (HTTPS), com opção de manter a sessão iniciada:
  a palavra-passe fica cifrada com o Android Keystore e a sessão renova-se sozinha.
- Navegação por pastas com breadcrumbs, pull-to-refresh e ordenação por nome,
  tamanho ou data.
- Miniaturas de imagens e ícones por tipo de ficheiro.
- Upload de ficheiros e pastas inteiras (TUS, em blocos de 10 MiB), com pausa,
  retoma e continuação depois de falhas de rede ou de fechar a app.
- Download de ficheiros (com retoma), de pastas (mantendo a estrutura) e de pastas
  como ZIP.
- Criar pastas, mudar o nome e apagar.
- Material 3 com cores dinâmicas e ícone temático (Android 12+ / 13+).
