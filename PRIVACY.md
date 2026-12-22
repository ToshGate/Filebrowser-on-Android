# Política de privacidade — File Browser para Android

Esta app é um cliente para servidores [File Browser](https://github.com/filebrowser/filebrowser)
geridos pelo próprio utilizador. O programador da app não recolhe, não recebe e não tem
acesso a quaisquer dados.

**Dados guardados no dispositivo**
- Endereço, nome e utilizador de cada servidor adicionado.
- Palavra-passe de cada servidor, apenas se o utilizador activar "Guardar palavra-passe".
  Fica cifrada com uma chave do Android Keystore que não sai do dispositivo. É apagada
  ao terminar sessão nesse servidor ou ao removê-lo.
- Fila de uploads e downloads em curso.

**Dados enviados**
- As credenciais e os ficheiros de cada servidor são enviados exclusivamente para esse
  servidor. Com endereços `https://` a ligação é cifrada; com `http://` (pensado para a
  rede local) não é, e a app avisa disso.
- A app não usa serviços de análise, publicidade nem relatórios de erros de terceiros.

**Permissões**
- Internet: comunicar com os servidores do utilizador.
- Notificações: mostrar o progresso das transferências.
- Serviço em primeiro plano (sincronização de dados): continuar transferências com a
  app em segundo plano.
- Biometria: usada apenas pelo sistema Android para desbloquear a app, se o utilizador
  activar o bloqueio. A app não tem acesso às impressões digitais nem ao rosto.
- Os ficheiros do telemóvel só são acedidos quando o utilizador os escolhe no selector
  do sistema.
