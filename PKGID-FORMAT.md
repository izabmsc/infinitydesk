# Backup InfinityDesk (.pkgid), versão 1

`.pkgid` é um formato próprio do aplicativo, com estrutura aberta. A extensão não impede ferramentas externas de lerem o conteúdo. Esta versão **não tem criptografia nem senha**.

O contêiner usa ZIP e inclui:

- `manifest.idesk`: linhas `chave=valorEmBase64UTF8`, sem comandos executáveis.
- `drivers/oemN.inf/...`: arquivos exportados pelo PnPUtil, com INF, catálogos e binários do pacote.

Campos do manifesto: `format=InfinityDesk`, `version=1`, `architecture`, `created` (UTC), `machine`, `count`, `fileCount`; `package.N.id/name/provider/driverVersion/hardwareIds/inf`; `file.N.path/sha256`.

O exportador consulta os dispositivos presentes no inventário `Win32_PnPSignedDriver`, agrupa os pacotes `oemN.inf` e chama `pnputil /export-driver` para cada grupo. Drivers internos do Windows e aplicativos auxiliares dos fabricantes não são exportados. Um backup de segurança pode registrar zero pacotes de terceiros, situação comum após uma instalação limpa.

A importação verifica formato, versão, contagens, caminhos relativos, duplicatas sem diferença de maiúsculas/minúsculas e SHA-256 de todos os arquivos. A extração está limitada a 12 GiB e 50.000 arquivos. Os hashes detectam corrupção; **não comprovam a origem/autenticidade**. Um arquivo modificado com um manifesto recalculado não é autenticado por esses hashes.

O app compara arquitetura e IDs de hardware para a seleção preliminar. A instalação usa o PnPUtil, sujeito às verificações de assinatura, compatibilidade e classificação do próprio Windows. O app não força um driver de classificação inferior e não habilita modos que aceitem drivers sem assinatura.

Antes da reinstalação, exporta um backup de segurança local e exige a criação e confirmação de um novo ponto de restauração. Se alguma dessas etapas falhar, a instalação não começa. Os pacotes selecionados são processados individualmente, com resultado no histórico. Não é usado `/reboot`; reinicializações de drivers ficam a cargo do usuário.

Para futura confidencialidade, uma nova versão do formato poderá adicionar criptografia com senha. Isso é diferente de simplesmente trocar a extensão de um ZIP.
