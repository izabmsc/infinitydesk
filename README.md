# InfinityDesk

Aplicativo desktop em **Java 21 + JavaFX**, em português, para gerenciamento de drivers no Windows. Versão 0.4: instalação por driver dentro do app, busca e download de pacotes do catálogo oficial, Windows Update, monitoramento, backup/importação `.pkgid` e pontos de restauração.

## Abrir

Para usar o programa já gerado, abra **Abrir InfinityDesk.lnk** na pasta do projeto, ou **InfinityDesk.exe** dentro de `dist/InfinityDesk-0.5.0/InfinityDesk`. Mantenha essa pasta inteira: ela contém o Java portátil e as bibliotecas. Não exige Java ou Maven instalados no computador.

Para desenvolver/recompilar:

1. Execute `preparar-ambiente.cmd`; ele prepara as ferramentas e compila/testa.
2. Execute `criar-executavel.cmd` para gerar um novo aplicativo portátil e atualizar o atalho.
3. `iniciar-infinitydesk.cmd` continua disponível para executar o código compilado em desenvolvimento.

Os componentes ficam dentro da pasta: `.tools` (Java e Maven), `.m2` (dependências de compilação), `.runtime/javafx` (bibliotecas de execução), `.downloads` (arquivos oficiais verificados) e `target/classes` (interface compilada). Nada é instalado globalmente e o PATH do Windows não é alterado. O app abre sem administrador; operações de exportação, instalação e restauração solicitam elevação pelo UAC do Windows. Depois de preparado, o iniciador não precisa de internet. Windows x64 é o alvo desta configuração.

Para editar e recompilar, execute novamente a preparação. Desenvolvedores com JDK 21 e Maven próprios também podem usar `mvn javafx:run`.

Os downloads de Java e Maven são conferidos por SHA-256/SHA-512 publicados nas respectivas fontes HTTPS. As licenças dos componentes acompanham suas distribuições.

## O que experimentar

- Clique em **Analisar computador** para consultar o inventário real e os drivers oferecidos pelo Windows Update. A busca online pode levar alguns minutos e pode ser cancelada antes de instalar qualquer coisa.
- Busque por nome ou fabricante, filtre ausentes/atualizações e selecione um ou vários itens.
- **Instalar selecionados** pede confirmação, apresenta termos de licença quando necessários, solicita permissão de administrador, faz backup dos pacotes atuais, exige um novo ponto de restauração e baixa/instala somente as ofertas selecionadas. Os resultados individuais e a necessidade de reinicializar ficam no histórico. Não reinicia automaticamente.
- Cada oferta do Windows Update tem um botão **Instalar** na própria linha, que confirma somente aquele driver. A seleção múltipla continua no rodapé.
- Quando não houver oferta, **Buscar pacote** consulta o Microsoft Update Catalog pelo ID real de hardware e lista pacotes publicados pelos fabricantes. **Baixar e verificar** resolve o arquivo CAB, baixa para `data/downloads`, confere o hash publicado pelo catálogo e verifica a tabela CAB antes de extrair.
- Depois do download, o app compara os IDs das seções de modelos INF, arquitetura, versão mínima de Windows e assinatura do catálogo. Apenas os INF aprovados podem ser marcados para instalação no próprio programa; backup e ponto de restauração continuam obrigatórios. O PnPUtil faz a validação final e pode manter um driver de melhor classificação.
- O fluxo de download não abre páginas genéricas nem executa JavaScript ou instaladores EXE da internet. A busca alternativa usa os pacotes de fabricantes distribuídos pelo catálogo oficial Microsoft; não promete cobertura de todos os sites ou formatos de fabricantes. BIOS/firmware e pacotes interativos não são instalados automaticamente.
- **Exportar drivers** salva um arquivo `.pkgid` com os pacotes de terceiros associados ao inventário de dispositivos instalado, metadados e hashes. O arquivo anterior nunca é sobrescrito.
- **Importar Backup de Drivers** verifica integridade, compara IDs de hardware e arquitetura e oferece seleção individual. O Windows faz a validação final e pode manter um driver de melhor classificação. Antes de instalar, o app exporta um backup automático em `.runtime/safety-backups` e exige um novo ponto de restauração. Se a proteção falhar, a instalação não começa. Reinicializações de drivers não são forçadas.
- **Ponto de restauração disponível** consulta pontos reais com data, horário e ID. **Criar ponto de restauração** verifica se um novo ponto apareceu no Windows. **Restaurar** exige confirmação e ciência da possível reinicialização antes de chamar o Windows.
- **Histórico** salva consultas relevantes, início de operações, resultados, falhas, preferências e solicitações de restauração. Não registra o uso de outros aplicativos.
- **Preferências** apresenta as regras previstas de busca e proteção.
- **Preferências → Aparência** alterna entre os modos claro e escuro, com preferência salva em `.runtime/preferences.properties`. No modo escuro, a logo é exibida em branco, sem moldura.
- **Meus drivers** mostra nome, marca/modelo, processador, RAM e adaptadores de vídeo reais, consultados localmente no Windows. GPUs integradas e dedicadas aparecem pelo nome informado pelo sistema. A consulta ocorre em segundo plano; campos indisponíveis são identificados sem inventar dados.
- O ícone representa notebook ou desktop conforme a classificação do Windows. CPU e RAM têm monitoramento local a cada 3 segundos; unidades mostram capacidade e espaço livre.
- O uso de GPU usa os contadores disponíveis do Windows, agregados por motor, mostrando o motor mais ocupado. Sensores de temperatura são lidos de provedores WMI de LibreHardwareMonitor/OpenHardwareMonitor quando já estiverem disponíveis. Nenhum driver de monitoramento é instalado pelo app. Quando a máquina não expõe uma leitura, aparece **Indisponível**.

Não há dispositivos, versões ou contagens de demonstração na lista. Se o Windows Update falhar, o app preserva o inventário local e informa a falha, sem inventar ofertas. O Windows Update Agent respeita o serviço e as políticas configurados na máquina. Dispositivos desativados são identificados pelo código do Windows e não são apresentados como drivers ausentes.

Não habilitamos a Proteção do Sistema nem alteramos o limite de frequência de pontos automaticamente; se o Windows bloquear a criação, a instalação não começa e o app informa a falha. Backup, instalação e restauração são operações reais, executadas somente quando solicitadas pelo usuário.

No executável portátil, preferências, histórico, caches e backups de segurança ficam na subpasta **data**, ao lado do `.exe`. Em desenvolvimento, ficam em `.runtime`. Para mover o aplicativo e preservar seus registros, copie a pasta inteira. O arquivo `.pkgid` exportado é salvo no destino escolhido por você.

O `.pkgid` é um formato próprio e aberto, não um arquivo criptografado. Ferramentas externas também podem inspecionar seu contêiner. Ver [especificação do formato](PKGID-FORMAT.md).

Os três cartões acima da lista são filtros clicáveis (todos os dispositivos, ausentes e atualizações). Cada dispositivo mostra categoria e função, com identificadores recolhidos em Detalhes técnicos. Ofertas sem correspondência única em dispositivo conectado e múltiplas ofertas para o mesmo hardware não são escolhidas arbitrariamente.

## Cobertura

O inventário, a instalação de ofertas do Windows Update, o download e instalação de CABs do catálogo oficial, o backup e a restauração estão conectados. A busca alternativa consulta a primeira página do Catálogo Microsoft e verifica os pacotes em segundo plano, sem pedir ao usuário que escolha entre versões do Windows ou arquivos INF. Só uma correspondência aprovada e sem ambiguidade é oferecida para confirmação; versões inferiores, dispositivos desativados e substituições sem versão/data de referência conhecida são bloqueados. A busca tem limite de 8 downloads únicos, 128 MiB por arquivo e 512 MiB totais; atingir um limite não significa que não exista driver no catálogo. Pacotes sem assinatura validada, arquivos alterados ou sem correspondência de hardware não são habilitados para instalação. A cobertura depende dos pacotes publicados para esse hardware e das políticas do Windows.

Para formatar, salve o backup fora da unidade a apagar. A exportação não inclui drivers internos do Windows nem aplicativos auxiliares dos fabricantes.

## Estrutura

- `src/main/java/br/com/infinitydesk/InfinityDeskApp.java`: interface, navegação e orquestração.
- `DeviceInfo.java` e `PerformanceMonitor.java`: inventário e monitoramento somente de leitura.
- `WindowsService.java` e `src/main/resources/windows-service.ps1`: operações fixas do Windows, solicitações de UAC e resultados por operação.
- `BackupArchive.java`: extração, validação e integridade de `.pkgid`.
- `ActivityLog.java`: histórico persistente local.
- `Launcher.java` e `AppPaths.java`: inicialização do executável e diretório de dados portátil.
- `MicrosoftCatalog.java` e `CabValidator.java`: busca, URLs de arquivos oficiais, download com hash e validação de caminhos/limites antes da extração de CABs.
- `src/main/resources/styles.css`: aparência da interface.
- `src/main/resources/branding/infinitydesk-logo.png`: logo utilizada no aplicativo.
- `pom.xml`: configuração de compilação.
- `preparar-ambiente.ps1`: preparação local com downloads oficiais e verificação de integridade.
- `criar-executavel.ps1`: ícone, runtime reduzido, executável nativo via jpackage e atalho local.

## Verificação

`preparar-ambiente.cmd` compila e executa os testes de arquivos `.pkgid`. Os testes não instalam drivers nem criam/restauram pontos. Instalação e restauração reais devem ser validadas em uma VM de teste antes de distribuição.

`powershell -NoProfile -File src/test/powershell/WindowsUpdate.Tests.ps1` verifica o mapeamento de ofertas, inventário offline, aceite de licença e bloqueio da instalação quando não há proteção, usando dependências simuladas, sem instalar nada.

O executável aceita `--self-test` para abrir a árvore JavaFX, validar a renderização, registrar `data/launcher-check.txt` e encerrar sem executar análise ou instalação.

## APIs do Windows

- [PnPUtil](https://learn.microsoft.com/en-us/windows-hardware/drivers/devtest/pnputil-command-syntax)
- [System Restore](https://learn.microsoft.com/en-us/windows/win32/sr/systemrestore)
- [Criação de pontos de restauração](https://learn.microsoft.com/en-us/windows/win32/sr/using-system-restore)

## Referências dos componentes

- [Eclipse Temurin](https://adoptium.net/temurin/releases/)
- [Apache Maven](https://maven.apache.org/)
- [OpenJFX](https://openjfx.io/)
