param([Parameter(Mandatory=$true)][string]$RequestFile, [Parameter(Mandatory=$true)][string]$ResultFile)
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
$utf8 = New-Object System.Text.UTF8Encoding($false)
function Read-Fields([string]$Path) {
    $map = @{}
    foreach ($line in [IO.File]::ReadAllLines($Path, $utf8)) {
        $pos = $line.IndexOf('=')
        if ($pos -gt 0) { $map[$line.Substring(0,$pos)] = $utf8.GetString([Convert]::FromBase64String($line.Substring($pos+1))) }
    }
    return $map
}
function Write-Fields([string]$Path, $Map) {
    $lines = foreach ($key in $Map.Keys) { $key + '=' + [Convert]::ToBase64String($utf8.GetBytes([string]$Map[$key])) }
    [IO.File]::WriteAllLines($Path, [string[]]$lines, $utf8)
}
function Require-Admin {
    $identity = [Security.Principal.WindowsIdentity]::GetCurrent()
    if (-not (New-Object Security.Principal.WindowsPrincipal($identity)).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
        throw 'Esta operacao precisa de permissao de administrador.'
    }
}
function Add-Activity([string]$Message) {
    $line = [DateTimeOffset]::Now.ToString('o') + "`t" + [Convert]::ToBase64String($utf8.GetBytes($Message)) + "`n"
    [IO.File]::AppendAllText($request['history'], $line, $utf8)
}
function Include-Points {
    $points = @(Get-Points)
    $response['count'] = [string]$points.Count
    for ($i=0; $i -lt $points.Count; $i++) {
        $point = $points[$i]
        $response["point.$i.id"] = [string]$point.SequenceNumber
        $response["point.$i.name"] = [string]$point.Description
        $response["point.$i.date"] = [Management.ManagementDateTimeConverter]::ToDateTime($point.CreationTime).ToString('dd/MM/yyyy HH:mm:ss')
    }
}
function Get-Points {
    return @(Get-ComputerRestorePoint -ErrorAction Stop | Sort-Object SequenceNumber -Descending)
}
function New-VerifiedPoint([string]$Description) {
    $before = @(Get-Points | ForEach-Object { $_.SequenceNumber })
    Checkpoint-Computer -Description $Description -RestorePointType MODIFY_SETTINGS -ErrorAction Stop
    $newPoint = Get-Points | Where-Object { $_.SequenceNumber -notin $before } | Select-Object -First 1
    if (-not $newPoint) { throw 'O Windows nao criou um novo ponto. Verifique a Protecao do Sistema, o espaco livre e o limite de frequencia de criacao (normalmente 24 horas).' }
    return $newPoint
}
function Invoke-ExportDriver([string]$Inf, [string]$Destination) {
    $output = & "$env:SystemRoot\System32\pnputil.exe" /export-driver $Inf $Destination 2>&1
    if ($LASTEXITCODE -ne 0) { throw "Nao foi possivel exportar $Inf. $($output -join ' ')" }
}
function Export-Packages([string]$Folder, [bool]$AllowEmpty=$false) {
    New-Item -ItemType Directory -Path $Folder -ErrorAction Stop | Out-Null
    $entities = @{}
    foreach ($item in @(Get-CimInstance Win32_PnPEntity)) { if ($item.DeviceID) { $entities[$item.DeviceID] = $item } }
    $groups = @(Get-CimInstance Win32_PnPSignedDriver | Where-Object { $_.InfName -match '^oem[0-9]+\.inf$' -and $_.DeviceID } | Group-Object InfName)
    if ($groups.Count -eq 0 -and -not $AllowEmpty) { throw 'Nenhum pacote de driver de terceiros instalado foi encontrado para exportacao.' }
    New-Item -ItemType Directory -Path (Join-Path $Folder 'drivers') -Force | Out-Null
    $manifest = @{ format='InfinityDesk'; version='1'; architecture=$env:PROCESSOR_ARCHITECTURE; created=(Get-Date).ToUniversalTime().ToString('o'); machine=$env:COMPUTERNAME; count=[string]$groups.Count }
    $index = 0
    foreach ($group in $groups) {
        $id = $group.Name
        $target = Join-Path $Folder ('drivers\' + $id)
        New-Item -ItemType Directory -Path $target -Force | Out-Null
        Invoke-ExportDriver $id $target
        $first = $group.Group[0]
        $ids = @(foreach ($driver in $group.Group) { if ($entities.ContainsKey($driver.DeviceID)) { $entities[$driver.DeviceID].HardwareID; $entities[$driver.DeviceID].CompatibleID } }) | Where-Object { $_ } | Sort-Object -Unique
        $prefix = 'package.' + $index + '.'
        $manifest[$prefix+'id'] = $id
        $manifest[$prefix+'name'] = [string]$first.DeviceName
        $manifest[$prefix+'provider'] = [string]$first.DriverProviderName
        $manifest[$prefix+'driverVersion'] = [string]$first.DriverVersion
        $manifest[$prefix+'hardwareIds'] = $ids -join "`n"
        $inf = @(Get-ChildItem -LiteralPath $target -Recurse -File -Filter '*.inf')
        if ($inf.Count -ne 1) { throw "Pacote exportado sem um INF unico: $id" }
        $manifest[$prefix+'inf'] = $inf[0].FullName.Substring($Folder.Length+1).Replace('\','/')
        $index++
    }
    $files = @(Get-ChildItem -LiteralPath (Join-Path $Folder 'drivers') -Recurse -File)
    $manifest['fileCount'] = [string]$files.Count
    for ($i=0; $i -lt $files.Count; $i++) {
        $manifest["file.$i.path"] = $files[$i].FullName.Substring($Folder.Length+1).Replace('\','/')
        $manifest["file.$i.sha256"] = (Get-FileHash -LiteralPath $files[$i].FullName -Algorithm SHA256).Hash.ToLowerInvariant()
    }
    Write-Fields (Join-Path $Folder 'manifest.idesk') $manifest
    return $manifest
}
function Compress-Package([string]$Folder, [string]$Destination) {
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    if (Test-Path -LiteralPath $Destination) { throw 'O arquivo de destino ja existe. Escolha um novo nome para preservar o backup anterior.' }
    $partial = $Destination + '.partial-' + [guid]::NewGuid().ToString('N')
    try {
        [IO.Compression.ZipFile]::CreateFromDirectory($Folder, $partial, [IO.Compression.CompressionLevel]::Optimal, $false)
        [IO.File]::Move($partial, $Destination)
    } finally {
        if ([IO.File]::Exists($partial)) { [IO.File]::Delete($partial) }
    }
}
function Get-CompatiblePackages($Manifest) {
    $ids = @{}
    foreach ($device in @(Get-CimInstance Win32_PnPEntity)) {
        foreach ($id in @($device.HardwareID) + @($device.CompatibleID)) { if ($id) { $ids[$id.ToUpperInvariant()] = $true } }
    }
    $count = [int]$Manifest['count']
    $compatible = @{}
    for ($i=0; $i -lt $count; $i++) {
        $prefix = "package.$i."
        $match = $false
        foreach ($id in ($Manifest[$prefix+'hardwareIds'] -split "`n")) { if ($id -and $ids.ContainsKey($id.ToUpperInvariant())) { $match = $true } }
        $compatible[$Manifest[$prefix+'id']] = ($match -and $Manifest['architecture'] -eq $env:PROCESSOR_ARCHITECTURE)
    }
    return $compatible
}

function New-UpdateSession {
    $session = New-Object -ComObject Microsoft.Update.Session
    $session.ClientApplicationID = 'InfinityDesk'
    return $session
}
function New-UpdateCollection { return ,(New-Object -ComObject Microsoft.Update.UpdateColl) }
function Text-Hash([string]$Text) {
    $hash=[Security.Cryptography.SHA256]::Create()
    try { return ([BitConverter]::ToString($hash.ComputeHash($utf8.GetBytes($Text)))).Replace('-','').ToLowerInvariant() }
    finally { $hash.Dispose() }
}
function Is-FirmwareUpdate($Update) {
    return ([string]$Update.DriverClass -ieq 'Firmware' -or [string]$Update.DriverHardwareID -like 'UEFI\*' -or [string]$Update.Title -match '\b(BIOS|Firmware)\b')
}
function Read-InfSections([string]$File) {
    $sections=@{}; $current=''
    foreach($raw in [IO.File]::ReadAllLines($File)) {
        $line=($raw -replace '\s*;.*$','').Trim()
        if($line -match '^\[([^\]]+)\]$') { $current=$Matches[1]; if(-not $sections.ContainsKey($current)) { $sections[$current]=New-Object Collections.Generic.List[string] }; continue }
        if($line -and $current) { $sections[$current].Add($line) }
    }
    return $sections
}
function Inf-Value($Sections,[string]$Key) {
    foreach($line in $Sections['Version']) {
        $parts=$line -split '=',2
        if($parts.Count -eq 2 -and $parts[0].Trim() -ieq $Key) { return $parts[1].Trim().Trim('"') }
    }
    return ''
}
function Target-HardwareIds([string]$Target,[string]$Instance) {
    $ids=@{}
    foreach($device in @(Get-CimInstance Win32_PnPEntity -OperationTimeoutSec 15)) {
        $all=@($device.HardwareID)+@($device.CompatibleID)
        if($device.Present -ne $false -and $Target -in $all -and (-not $Instance -or $device.PNPDeviceID -ieq $Instance)) {
            foreach($id in @($device.CompatibleID)) { if($id) { $ids[$id.ToUpperInvariant()]='compatible' } }
            foreach($id in @($device.HardwareID)) { if($id) { $ids[$id.ToUpperInvariant()]='hardware' } }
        }
    }
    return $ids
}
function Target-DeviceState([string]$Target,[string]$Instance) {
    $devices=@(Get-CimInstance Win32_PnPEntity -OperationTimeoutSec 15 | Where-Object { $_.Present -ne $false -and ($Target -in (@($_.HardwareID)+@($_.CompatibleID))) -and (-not $Instance -or $_.PNPDeviceID -ieq $Instance) })
    $state=@{verified='False';problem='';currentVersion='';currentDate='';class='';instance='';reason='Nao foi possivel identificar um unico dispositivo conectado para este pacote.'}
    if($devices.Count -ne 1) { return $state }
    $device=$devices[0];$state['instance']=[string]$device.PNPDeviceID;$state['class']=[string]$device.PNPClass;$state['problem']=[string]$device.ConfigManagerErrorCode
    $drivers=@(Get-CimInstance Win32_PnPSignedDriver -OperationTimeoutSec 15 | Where-Object { $_.DeviceID -ieq $device.PNPDeviceID })
    if($drivers.Count -eq 1) {
        $state['currentVersion']=[string]$drivers[0].DriverVersion
        try { $date=$drivers[0].DriverDate;if($date -isnot [datetime]) { $date=[Management.ManagementDateTimeConverter]::ToDateTime([string]$date) };$state['currentDate']=$date.ToUniversalTime().ToString('yyyy-MM-dd') } catch { }
    }
    $state['verified']='True';return $state
}
function Catalog-Action($Info,$State) {
    if($Info['compatible'] -ne 'True' -or $State['verified'] -ne 'True') { return 'unverified' }
    if($State['problem'] -eq '22') { return 'disabled' }
    if($State['class'] -and $State['class'] -notin @('Unknown','Other') -and $Info['class'] -ine $State['class']) { return 'unverified' }
    if($State['problem'] -eq '28') { return 'install' }
    if(-not $State['currentVersion'] -or -not $Info['offeredVersion'] -or -not $State['currentDate'] -or -not $Info['driverDate']) { return 'unverified' }
    try {
        $current=[version]$State['currentVersion'];$offered=[version]$Info['offeredVersion']
        $oldDate=[datetime]::ParseExact($State['currentDate'],'yyyy-MM-dd',[cultureinfo]::InvariantCulture)
        $newDate=[datetime]::ParseExact($Info['driverDate'],'yyyy-MM-dd',[cultureinfo]::InvariantCulture)
    } catch { return 'unverified' }
    if($offered -lt $current -or $newDate -lt $oldDate) { return 'older' }
    if($offered -eq $current -and $newDate -eq $oldDate) {
        if($State['problem'] -and $State['problem'] -ne '0') { return 'reinstall' }
        return 'current'
    }
    return 'update'
}
function Inf-Compatibility([string]$File,[string]$Root,$HardwareIds,$State=$null) {
    $sections=Read-InfSections $File
    $class=Inf-Value $sections 'Class'
    $result=@{compatible='False';reason='Nenhuma correspondencia exata de hardware, arquitetura e Windows neste INF.';version=(Inf-Value $sections 'DriverVer');signer='';class=$class;action='unverified';currentVersion='';offeredVersion='';driverDate='';fingerprint=''}
    $ver=$result['version'] -split ',',2
    if($ver.Count -eq 2) { $result['offeredVersion']=$ver[1].Trim();try {$result['driverDate']=([datetime]::Parse($ver[0].Trim(),[cultureinfo]::GetCultureInfo('en-US'))).ToString('yyyy-MM-dd')} catch { } }
    if($State) { $result['currentVersion']=$State['currentVersion'] }
    if($class -ieq 'Firmware' -or $class.Contains('%')) { $result['reason']='Classe de firmware ou classe nao identificada; instalacao automatica bloqueada.'; return $result }
    $architecture=switch($env:PROCESSOR_ARCHITECTURE) { 'AMD64' {'amd64'} 'ARM64' {'arm64'} 'x86' {'x86'} default { 'unsupported' } }
    $build=[int](Get-ItemProperty 'HKLM:\SOFTWARE\Microsoft\Windows NT\CurrentVersion').CurrentBuildNumber
    $modelSections=New-Object Collections.Generic.List[string]
    foreach($line in $sections['Manufacturer']) {
        $entry=$line -split '=',2; if($entry.Count -ne 2) { continue }
        $parts=@($entry[1] -split ',' | ForEach-Object { $_.Trim().Trim('"') })
        if($parts.Count -eq 1 -and $architecture -eq 'x86') { $modelSections.Add($parts[0]) }
        for($i=1;$i -lt $parts.Count;$i++) {
            $decoration=$parts[$i]
            if($decoration -notmatch ('^NT'+[regex]::Escape($architecture)+'(?:\.|$)')) { continue }
            $suffix=$decoration.Substring(('NT'+$architecture).Length).TrimStart('.')
            if($suffix) {
                $os=$suffix -split '\.'
                if($os.Count -ge 1 -and $os[0] -match '^[0-9]+$' -and [int]$os[0] -gt [Environment]::OSVersion.Version.Major) { continue }
                if($os.Count -ge 5 -and $os[4] -match '^[0-9]+$' -and [int]$os[4] -gt $build) { continue }
                if($os.Count -ge 3 -and $os[2] -and $os[2] -ne '1') { continue }
                if($os.Count -ge 4 -and $os[3] -and $os[3] -ne '0') { continue }
            }
            $modelSections.Add($parts[0]+'.'+$decoration)
        }
    }
    $match=$false
    foreach($section in $modelSections) {
        foreach($line in $sections[$section]) {
            $entry=$line -split '=',2; if($entry.Count -ne 2) { continue }
            $parts=$entry[1] -split ','
            for($i=1;$i -lt $parts.Count;$i++) { $id=$parts[$i].Trim().Trim('"').ToUpperInvariant(); if($HardwareIds.ContainsKey($id) -and [string]$HardwareIds[$id] -ne 'compatible' -and $id -notlike 'UEFI\*') { $match=$true } }
        }
    }
    if(-not $match) { return $result }
    $catalog=Inf-Value $sections ('CatalogFile.NT'+$architecture)
    if(-not $catalog) { $catalog=Inf-Value $sections 'CatalogFile' }
    if(-not $catalog -or $catalog.Contains('%')) { $result['reason']='Catalogo de assinatura do pacote nao identificado.'; return $result }
    $cat=[IO.Path]::GetFullPath((Join-Path (Split-Path -Parent $File) $catalog))
    $base=[IO.Path]::GetFullPath($Root).TrimEnd('\')+'\'
    if(-not $cat.StartsWith($base,[StringComparison]::OrdinalIgnoreCase) -or -not (Test-Path -LiteralPath $cat -PathType Leaf)) { $result['reason']='Arquivo de assinatura ausente ou fora do pacote.'; return $result }
    $signature=Get-AuthenticodeSignature -LiteralPath $cat
    if($signature.Status -ne 'Valid') { $result['reason']='A assinatura do catalogo nao foi validada pelo Windows: '+$signature.Status; return $result }
    $result['signer']=[string]$signature.SignerCertificate.Subject
    $result['compatible']='True'; $result['reason']='IDs de hardware, arquitetura e assinatura conferidos. A instalacao final e validada pelo Windows.'
    $result['fingerprint']=(Get-FileHash -LiteralPath $File -Algorithm SHA256).Hash+':'+(Get-FileHash -LiteralPath $cat -Algorithm SHA256).Hash
    if($State) { $result['action']=Catalog-Action $result $State }
    return $result
}
function Inspect-CatalogCab {
    $cab=[IO.Path]::GetFullPath($request['cab'])
    if([IO.Path]::GetExtension($cab) -ine '.cab' -or (Get-FileHash -LiteralPath $cab -Algorithm SHA256).Hash -ine $request['sha256']) { throw 'O arquivo CAB foi alterado ou e invalido.' }
    $folder=Join-Path $job 'catalog-package'
    New-Item -ItemType Directory -Path $folder | Out-Null
    $output=& "$env:SystemRoot\System32\expand.exe" '-F:*' $cab $folder 2>&1
    if($LASTEXITCODE -ne 0) { throw ('O Windows nao conseguiu extrair o pacote: '+($output -join ' ')) }
    if(Get-ChildItem -LiteralPath $folder -Recurse -Force | Where-Object { $_.Attributes -band [IO.FileAttributes]::ReparsePoint }) { throw 'O pacote contem vinculos de arquivo nao permitidos.' }
    $ids=Target-HardwareIds $request['hardware'] $request['instance']
    $state=Target-DeviceState $request['hardware'] $request['instance']
    $infs=@(Get-ChildItem -LiteralPath $folder -Recurse -File -Filter '*.inf')
    if($infs.Count -eq 0) { throw 'O arquivo baixado nao contem um pacote INF de driver.' }
    $metadata=@{format='InfinityDeskCatalog';version='1';hardware=$request['hardware'];instance=$state['instance'];cab=$cab;sha256=$request['sha256'];count=[string]$infs.Count}
    $response['count']=[string]$infs.Count; $response['folder']=$folder
    for($i=0;$i -lt $infs.Count;$i++) {
        $info=Inf-Compatibility $infs[$i].FullName $folder $ids $state
        $relative=$infs[$i].FullName.Substring($folder.Length+1)
        $metadata["package.$i.inf"]=$relative
        $response["package.$i.inf"]=$relative
        foreach($key in $info.Keys) { $response["package.$i.$key"]=[string]$info[$key] }
    }
    $files=@(Get-ChildItem -LiteralPath $folder -Recurse -File)
    $metadata['fileCount']=[string]$files.Count
    for($i=0;$i -lt $files.Count;$i++) { $metadata["file.$i.path"]=$files[$i].FullName.Substring($folder.Length+1); $metadata["file.$i.sha256"]=(Get-FileHash -LiteralPath $files[$i].FullName -Algorithm SHA256).Hash }
    Write-Fields (Join-Path $folder 'catalog-manifest.txt') $metadata
    Add-Activity ('DOWNLOAD VERIFICADO: pacote CAB salvo em '+$cab+'. '+$infs.Count+' INF(s) analisado(s).')
}
function Install-CatalogCab {
    Require-Admin
    $folder=[IO.Path]::GetFullPath($request['folder']).TrimEnd('\')
    $metadata=Read-Fields (Join-Path $folder 'catalog-manifest.txt')
    if($metadata['format'] -ne 'InfinityDeskCatalog' -or $metadata['version'] -ne '1') { throw 'Manifesto de pacote invalido.' }
    if((Get-FileHash -LiteralPath $metadata['cab'] -Algorithm SHA256).Hash -ine $metadata['sha256']) { throw 'O arquivo CAB original foi alterado.' }
    if(Get-ChildItem -LiteralPath $folder -Recurse -Force | Where-Object { $_.Attributes -band [IO.FileAttributes]::ReparsePoint }) { throw 'Vinculos de arquivo nao sao permitidos no pacote.' }
    for($i=0;$i -lt [int]$metadata['fileCount'];$i++) {
        $file=[IO.Path]::GetFullPath((Join-Path $folder $metadata["file.$i.path"]))
        if(-not $file.StartsWith($folder+'\',[StringComparison]::OrdinalIgnoreCase) -or (Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash -ine $metadata["file.$i.sha256"]) { throw 'Um arquivo do pacote foi alterado.' }
    }
    $ids=Target-HardwareIds $metadata['hardware'] $metadata['instance']; $packages=@()
    $state=Target-DeviceState $metadata['hardware'] $metadata['instance']
    foreach($index in @($request['indices'] -split "`n" | Where-Object { $_ })) {
        if($index -notmatch '^[0-9]+$' -or [int]$index -ge [int]$metadata['count']) { throw 'Selecao de pacote invalida.' }
        $inf=[IO.Path]::GetFullPath((Join-Path $folder $metadata["package.$index.inf"]))
        if(-not $inf.StartsWith($folder+'\',[StringComparison]::OrdinalIgnoreCase)) { throw 'INF fora do pacote.' }
        $check=Inf-Compatibility $inf $folder $ids $state
        if($check['compatible'] -ne 'True' -or $check['action'] -notin @('install','update','reinstall')) { throw 'O pacote nao foi aprovado para este dispositivo, ou nao e uma substituicao segura da versao instalada. Faca uma nova verificacao.' }
        $packages+=@{id=$metadata["package.$index.inf"];inf=$inf}
    }
    if($packages.Count -eq 0) { throw 'Nenhum INF compativel foi selecionado.' }
    $safety=Join-Path $request['safetyRoot'] ((Get-Date -Format 'yyyyMMdd-HHmmss')+'-'+[guid]::NewGuid().ToString('N'))
    New-Item -ItemType Directory -Path $safety -Force | Out-Null
    $response['safety']=Join-Path $safety 'antes-do-catalogo.pkgid'
    $null=Export-Packages (Join-Path $safety 'drivers-exportados') $true
    Compress-Package (Join-Path $safety 'drivers-exportados') $response['safety']
    Add-Activity ('CONCLUIDO: backup anterior a instalacao do catalogo: '+$response['safety'])
    $point=New-VerifiedPoint 'InfinityDesk - antes de instalar pacote do catalogo'
    Add-Activity ('CONCLUIDO: ponto de restauracao anterior ao catalogo, ID '+$point.SequenceNumber)
    $response['count']=[string]$packages.Count; $response['reboot']='False'; $failures=0
    for($i=0;$i -lt $packages.Count;$i++) {
        $package=$packages[$i]
        $output=& "$env:SystemRoot\System32\pnputil.exe" /add-driver $package.inf /install 2>&1
        $code=$LASTEXITCODE
        $response["installed.$i.code"]=[string]$code; $response["installed.$i.message"]=$output -join "`n"
        if($code -eq 3010) { $response['reboot']='True' }; if($code -notin @(0,3010)) { $failures++ }
        Add-Activity ('RESULTADO CATALOGO: '+$package.id+'; codigo '+$code+'. '+($output -join ' '))
    }
    $response['message']='Instalacao processada pelo Windows. '+$failures+' pacote(s) com erro. O Windows pode manter um driver de melhor classificacao.'
    if($response['reboot'] -eq 'True') { $response['message']+=' Reinicie quando estiver pronto.' }
}
function Scan-Drivers {
    $devices = @(Get-CimInstance Win32_PnPEntity -OperationTimeoutSec 15 | Where-Object { $_.PNPDeviceID -and $_.Present -ne $false })
    $signed = @{}
    foreach ($driver in @(Get-CimInstance Win32_PnPSignedDriver -OperationTimeoutSec 15)) { if($driver.DeviceID) { $signed[$driver.DeviceID]=$driver } }
    $problems = @($devices | Where-Object { $_.ConfigManagerErrorCode -ne $null -and [int]$_.ConfigManagerErrorCode -ne 0 })
    $rows = New-Object System.Collections.Generic.List[object]
    $matched = @{}
    $uncertain=@{}
    $wuState='ok'; $wuMessage=''; $updateCount=0
    try {
        $session=New-UpdateSession
        $searcher=$session.CreateUpdateSearcher()
        $searcher.Online=$true
        # O servidor padrao respeita as politicas/WSUS configuradas pelo Windows; nao altera configuracoes do sistema.
        $found=$searcher.Search("IsInstalled=0 and IsHidden=0 and Type='Driver'")
        if([int]$found.ResultCode -notin @(2,3)) { throw ('A busca retornou o codigo '+$found.ResultCode) }
        if([int]$found.ResultCode -eq 3) { $wuState='partial'; $wuMessage='O Windows Update retornou resultados parciais.' }
        $offerCounts=@{}
        for($j=0;$j -lt $found.Updates.Count;$j++) {
            $offer=$found.Updates.Item($j);$offerHardware=[string]$offer.DriverHardwareID
            if($offerHardware -and -not (Is-FirmwareUpdate $offer)) { if(-not $offerCounts.ContainsKey($offerHardware)) {$offerCounts[$offerHardware]=0};$offerCounts[$offerHardware]++ }
        }
        for($i=0; $i -lt $found.Updates.Count; $i++) {
            $update=$found.Updates.Item($i)
            $hardware=[string]$update.DriverHardwareID
            $matching=@($devices | Where-Object { $hardware -and $hardware -in (@($_.HardwareID)+@($_.CompatibleID)) })
            if($matching.Count -ne 1 -or $offerCounts[$hardware] -gt 1) { foreach($item in $matching) { $uncertain[$item.PNPDeviceID]='O Windows Update retornou correspondencias ambiguas. Use Verificar driver para uma verificacao individual; nenhuma variante foi escolhida automaticamente.' };continue }
            if(@($matching | Where-Object { $matched.ContainsKey($_.PNPDeviceID) }).Count -gt 0) { continue }
            foreach($device in $matching) { $matched[$device.PNPDeviceID]=$true }
            $device=$matching | Select-Object -First 1
            $name=[string]$update.DriverModel
            if(-not $name) { $name=[string]$update.Title }
            if($device -and $device.Name) { $name=[string]$device.Name }
            $current='Nao identificado pelo Windows'
            $missing=($device -and [int]$device.ConfigManagerErrorCode -eq 28)
            if($missing) { $current='Nao instalado' }
            elseif($device -and $signed.ContainsKey($device.PNPDeviceID)) { $current=[string]$signed[$device.PNPDeviceID].DriverVersion }
            $versionMatches=[regex]::Matches([string]$update.Title,'(?<![0-9])[0-9]+(?:\.[0-9]+){2,}(?![0-9])')
            $version=[string]$update.Title
            if($versionMatches.Count -gt 0) { $version=$versionMatches[$versionMatches.Count-1].Value }
            $license=''; $licenseHash=''
            if(-not $update.EulaAccepted) { $license=[string]$update.EulaText; $licenseHash=Text-Hash $license }
            $key=[string]$update.Identity.UpdateID+':'+[string]$update.Identity.RevisionNumber
            $reason=''
            if(Is-FirmwareUpdate $update) { $key=''; $reason='Firmware: use o Windows Update ou a ferramenta oficial do fabricante.' }
            elseif($update.InstallationBehavior.CanRequestUserInput) { $key=''; $reason='Esta oferta exige interacao. Use Verificar driver para procurar um pacote compativel que possa ser instalado dentro do app.' }
            if([int]$device.ConfigManagerErrorCode -eq 22) { $key='';$reason='Este dispositivo esta desativado no Windows. Atualizar o driver nao o habilita.' }
            $target=$hardware.ToUpperInvariant(); if(-not $target) { $target=$key }
            $rows.Add(@{name=$name;hardware=$hardware;current=$current;available=$version;source='Windows Update';missing=[string][bool]$missing;key=$key;target=$target;license=$license;licenseHash=$licenseHash;reason=$reason;problem=[string]$device.ConfigManagerErrorCode;deviceClass=[string]$device.PNPClass;instance=[string]$device.PNPDeviceID;status=$(if((Is-FirmwareUpdate $update) -or [int]$device.ConfigManagerErrorCode -eq 22) {'inventory'} else {'offered'})})
            if(-not (Is-FirmwareUpdate $update) -and [int]$device.ConfigManagerErrorCode -ne 22) { $updateCount++ }
        }
    } catch { $wuState='unavailable'; $wuMessage='Nao foi possivel concluir a busca no Windows Update: '+$_.Exception.Message }
    foreach($device in $devices) {
        if($matched.ContainsKey($device.PNPDeviceID)) { continue }
        $current='Nao identificado pelo Windows'
        if([int]$device.ConfigManagerErrorCode -eq 28) { $current='Nao instalado' }
        elseif($signed.ContainsKey($device.PNPDeviceID)) { $current=[string]$signed[$device.PNPDeviceID].DriverVersion }
        $hardware=@($device.HardwareID) | Select-Object -First 1
        if(-not $hardware) { $hardware=[string]$device.PNPDeviceID }
        $rows.Add(@{name=[string]$device.Name;hardware=[string]$hardware;current=$current;available='Sem pacote oferecido pelo Windows Update';source='Windows';missing=[string]([int]$device.ConfigManagerErrorCode -eq 28);key='';target=[string]$hardware;license='';licenseHash='';reason=[string]$uncertain[$device.PNPDeviceID];problem=[string]$device.ConfigManagerErrorCode;deviceClass=[string]$device.PNPClass;instance=[string]$device.PNPDeviceID;status='inventory'})
    }
    $response['inventoryCount']=[string]$devices.Count
    $response['missingCount']=[string]@($devices | Where-Object { [int]$_.ConfigManagerErrorCode -eq 28 }).Count
    $response['updateCount']=[string]$updateCount
    $response['count']=[string]$rows.Count
    $response['wuState']=$wuState
    for($i=0; $i -lt $rows.Count; $i++) { foreach($field in $rows[$i].Keys) { $response["driver.$i.$field"]=[string]$rows[$i][$field] } }
    $response['message']=if($wuState -eq 'ok') { 'Analise concluida: '+$devices.Count+' dispositivos; '+$response['missingCount']+' sem driver; '+$updateCount+' oferta(s) de driver no Windows Update.' } else { $wuMessage+' O inventario local foi preservado. Verifique a internet e as politicas do Windows Update.' }
    Add-Activity ('ANALISE REAL: '+$response['message'])
}

function Install-UpdateDrivers {
    Require-Admin
    $selected=@($request['updates'] -split "`n" | Where-Object { $_ })
    if($selected.Count -eq 0) { throw 'Nenhuma atualizacao foi selecionada.' }
    $session=New-UpdateSession
    $searcher=$session.CreateUpdateSearcher(); $searcher.Online=$true
    $collection=New-UpdateCollection
    $seen=@{}
    foreach($spec in $selected) {
        $parts=$spec -split '\|'
        if($parts[0] -notmatch '^([0-9a-fA-F-]{36}):([0-9]+)$') { throw 'Identificador de atualizacao invalido.' }
        $id=[guid]$Matches[1]; $revision=[int]$Matches[2]
        if($seen.ContainsKey([string]$id)) { throw 'Atualizacao duplicada na selecao.' }; $seen[[string]$id]=$true
        $found=$searcher.Search("IsInstalled=0 and IsHidden=0 and Type='Driver' and UpdateID='$id' and RevisionNumber=$revision")
        if([int]$found.ResultCode -ne 2 -or $found.Updates.Count -ne 1) { throw 'Uma oferta mudou ou nao esta mais disponivel. Faca uma nova analise.' }
        $update=$found.Updates.Item(0)
        $liveDevices=@(Get-CimInstance Win32_PnPEntity -OperationTimeoutSec 15 | Where-Object { $_.Present -ne $false -and $update.DriverHardwareID -and $update.DriverHardwareID -in (@($_.HardwareID)+@($_.CompatibleID)) })
        if($liveDevices.Count -ne 1 -or @($liveDevices | Where-Object { [int]$_.ConfigManagerErrorCode -eq 22 }).Count -gt 0) { throw 'O dispositivo nao esta conectado ou esta desativado. Faca uma nova analise.' }
        if(Is-FirmwareUpdate $update) { throw 'Atualizacoes de BIOS/firmware devem ser realizadas pelo Windows Update ou pela ferramenta oficial do fabricante.' }
        if($update.InstallationBehavior.CanRequestUserInput) { throw ('O pacote exige um instalador interativo e deve ser instalado pelo Windows Update: '+$update.Title) }
        if(-not $update.EulaAccepted) {
            $expected=if($parts.Length -gt 1) { $parts[1] } else { '' }
            if($request['acceptLicenses'] -ne 'true' -or $expected -ne (Text-Hash ([string]$update.EulaText))) { throw 'Os termos de licenca precisam ser apresentados e aceitos novamente. Faca uma nova analise.' }
            $update.AcceptEula()
        }
        $null=$collection.Add($update)
    }
    $installer=$session.CreateUpdateInstaller(); $installer.Updates=$collection
    if($installer.IsBusy -or $installer.RebootRequiredBeforeInstallation) { throw 'O Windows esta ocupado ou precisa reiniciar antes de instalar. Reinicie e tente novamente.' }
    $safety=Join-Path $request['safetyRoot'] ((Get-Date -Format 'yyyyMMdd-HHmmss')+'-'+[guid]::NewGuid().ToString('N'))
    New-Item -ItemType Directory -Path $safety -Force | Out-Null
    $response['safety']=Join-Path $safety 'antes-do-windows-update.pkgid'
    $null=Export-Packages (Join-Path $safety 'drivers-exportados') $true
    Compress-Package (Join-Path $safety 'drivers-exportados') $response['safety']
    Add-Activity ('CONCLUIDO: backup anterior ao Windows Update: '+$response['safety'])
    $point=New-VerifiedPoint 'InfinityDesk - antes da atualizacao de drivers'
    Add-Activity ('CONCLUIDO: ponto de restauracao anterior ao Windows Update, ID '+$point.SequenceNumber)
    $response['pointId']=[string]$point.SequenceNumber
    Add-Activity ('DOWNLOAD: solicitados '+$collection.Count+' pacotes selecionados ao Windows Update.')
    $downloader=$session.CreateUpdateDownloader(); $downloader.Updates=$collection
    $download=$downloader.Download()
    for($i=0;$i -lt $collection.Count;$i++) { if(-not $collection.Item($i).IsDownloaded) { throw ('O download de um pacote falhou; nenhuma instalacao foi iniciada: '+$collection.Item($i).Title) } }
    Add-Activity 'CONCLUIDO: downloads selecionados confirmados pelo Windows Update.'
    $response['count']=[string]$collection.Count; $response['reboot']='False'
    $failures=0; $needsReboot=$false
    for($i=0;$i -lt $collection.Count;$i++) {
        # Um pacote por chamada tambem atende drivers que exigem instalacao exclusiva.
        $single=New-UpdateCollection; $null=$single.Add($collection.Item($i))
        $installer=$session.CreateUpdateInstaller(); $installer.Updates=$single; $installer.AllowSourcePrompts=$false
        $code=5; $message='Adiado: o Windows precisa reiniciar antes de continuar.'
        if(-not $installer.RebootRequiredBeforeInstallation) {
            try {
                $result=$installer.Install(); $item=$result.GetUpdateResult(0); $code=[int]$item.ResultCode
                $needsReboot=$needsReboot -or [bool]$result.RebootRequired
                $message=if($code -eq 2) { 'Instalado pelo Windows Update' } elseif($code -eq 3) { 'Concluido com avisos do Windows' } else { 'Falha/abortado; codigo '+$code+'; HRESULT '+$item.HResult }
            } catch { $code=4; $message=$_.Exception.Message }
        } else { $needsReboot=$true }
        $response["installed.$i.name"]=[string]$collection.Item($i).Title
        $response["installed.$i.code"]=[string]$code
        if($code -notin @(2,3)) { $failures++ }
        $response["installed.$i.message"]=$message
        Add-Activity ('RESULTADO WINDOWS UPDATE: '+$collection.Item($i).Title+' - '+$message)
    }
    $response['reboot']=[string][bool]$needsReboot
    $response['message']='Windows Update finalizado. '+$failures+' pacote(s) nao concluido(s).'
    if($needsReboot) { $response['message']+=' Reinicie o computador quando estiver pronto.' }
}

$response = @{ status='ok' }
try {
    $request = Read-Fields $RequestFile
    $job = Split-Path -Parent $RequestFile
    switch ($request['operation']) {
        'scan' { Scan-Drivers }
        'updateDrivers' { Install-UpdateDrivers }
        'inspectCab' { Inspect-CatalogCab }
        'installCatalog' { Install-CatalogCab }
        'points' {
            Include-Points
        }
        'createPoint' {
            Require-Admin
            $point = New-VerifiedPoint ('InfinityDesk - ' + (Get-Date -Format 'yyyy-MM-dd HH:mm:ss'))
            $response['id'] = [string]$point.SequenceNumber
            $response['message'] = 'Ponto de restauracao criado e confirmado no Windows.'
            Add-Activity ('CONCLUIDO: ponto de restauracao criado, ID ' + $point.SequenceNumber)
            Include-Points
        }
        'restorePoint' {
            Require-Admin
            if ($request['id'] -notmatch '^[0-9]+$') { throw 'Identificador de ponto invalido.' }
            $id = [int]$request['id']
            if (-not (Get-Points | Where-Object { $_.SequenceNumber -eq $id })) { throw 'Esse ponto de restauracao nao esta mais disponivel.' }
            # Restore-Computer inicia a restauracao e pode reiniciar o computador. A interface exige confirmacao explicita.
            Add-Activity ('SOLICITADO: restauracao do sistema pelo ponto ID ' + $id + '. O resultado final deve ser verificado apos reiniciar.')
            Restore-Computer -RestorePoint $id -Confirm:$false -ErrorAction Stop
            $response['message'] = 'Solicitacao de restauracao entregue ao Windows.'
        }
        'export' {
            Require-Admin
            $destination = [IO.Path]::GetFullPath($request['destination'])
            if ([IO.Path]::GetExtension($destination) -ine '.pkgid') { throw 'O destino deve usar a extensao .pkgid.' }
            $folder = Join-Path $job 'export'
            $manifest = Export-Packages $folder
            Compress-Package $folder $destination
            $response['count'] = $manifest['count']; $response['path'] = $destination
            $response['message'] = 'Backup de drivers exportado.'
            Add-Activity ('CONCLUIDO: backup .pkgid de ' + $manifest['count'] + ' pacotes exportado para ' + $destination)
        }
        'inspect' {
            $manifest = Read-Fields (Join-Path $request['folder'] 'manifest.idesk')
            if ($manifest['format'] -ne 'InfinityDesk' -or $manifest['version'] -ne '1') { throw 'Formato de backup nao suportado.' }
            $compatible = Get-CompatiblePackages $manifest
            $response['count'] = $manifest['count']
            for ($i=0; $i -lt [int]$manifest['count']; $i++) {
                $prefix = "package.$i."
                foreach ($field in @('id','name','provider','driverVersion','inf')) { $response[$prefix+$field] = $manifest[$prefix+$field] }
                $response[$prefix+'compatible'] = [string][bool]$compatible[$manifest[$prefix+'id']]
            }
        }
        'install' {
            Require-Admin
            $folder = [IO.Path]::GetFullPath($request['folder'])
            $manifest = Read-Fields (Join-Path $folder 'manifest.idesk')
            if ($manifest['format'] -ne 'InfinityDesk' -or $manifest['version'] -ne '1') { throw 'Formato de backup nao suportado.' }
            $compatible = Get-CompatiblePackages $manifest
            $selected = @($request['ids'] -split "`n" | Where-Object { $_ })
            if ($selected.Count -eq 0) { throw 'Nenhum pacote foi selecionado.' }
            $packages = @()
            foreach ($id in $selected) {
                if ($id -notmatch '^oem[0-9]+\.inf$' -or -not $compatible[$id]) { throw "Pacote incompativel: $id" }
                for ($i=0; $i -lt [int]$manifest['count']; $i++) {
                    if ($manifest["package.$i.id"] -eq $id) {
                        $inf = [IO.Path]::GetFullPath((Join-Path $folder $manifest["package.$i.inf"]))
                        if (-not $inf.StartsWith($folder + '\', [StringComparison]::OrdinalIgnoreCase) -or [IO.Path]::GetExtension($inf) -ine '.inf') { throw 'Caminho de pacote invalido.' }
                        $packages += @{ id=$id; inf=$inf }
                    }
                }
            }
            if ($packages.Count -ne $selected.Count) { throw 'Selecao de pacotes invalida.' }
            # Reconfere todos os hashes imediatamente antes da elevacao instalar qualquer pacote.
            for ($i=0; $i -lt [int]$manifest['fileCount']; $i++) {
                $file = [IO.Path]::GetFullPath((Join-Path $folder $manifest["file.$i.path"]))
                if (-not $file.StartsWith($folder + '\', [StringComparison]::OrdinalIgnoreCase)) { throw 'Arquivo fora da pasta de backup.' }
                if ((Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash -ine $manifest["file.$i.sha256"]) { throw 'A integridade de um arquivo do backup falhou.' }
            }
            $safety = Join-Path $request['safetyRoot'] ((Get-Date -Format 'yyyyMMdd-HHmmss') + '-' + [guid]::NewGuid().ToString('N'))
            New-Item -ItemType Directory -Path $safety -Force | Out-Null
            $response['safety'] = Join-Path $safety 'antes-da-importacao.pkgid'
            $null = Export-Packages (Join-Path $safety 'drivers-exportados') $true
            Compress-Package (Join-Path $safety 'drivers-exportados') $response['safety']
            Add-Activity ('CONCLUIDO: backup de seguranca anterior a importacao em ' + $response['safety'])
            $point = New-VerifiedPoint 'InfinityDesk - antes da importacao de drivers'
            Add-Activity ('CONCLUIDO: ponto de restauracao antes da importacao, ID ' + $point.SequenceNumber)
            $response['pointId'] = [string]$point.SequenceNumber
            $response['count'] = [string]$packages.Count
            $response['reboot'] = 'False'
            for ($i=0; $i -lt $packages.Count; $i++) {
                $package = $packages[$i]
                $output = & "$env:SystemRoot\System32\pnputil.exe" /add-driver $package.inf /install 2>&1
                $code = $LASTEXITCODE
                $response["installed.$i.id"] = $package.id
                $response["installed.$i.code"] = [string]$code
                $response["installed.$i.message"] = $output -join "`n"
                Add-Activity ('RESULTADO: pacote ' + $package.id + ', codigo Windows ' + $code + '. ' + ($output -join ' '))
                if ($code -eq 3010) { $response['reboot'] = 'True' }
            }
            $response['message'] = 'Pacotes processados pelo Windows. Um driver de melhor classificacao pode ser mantido.'
        }
        'storage' {
            $volumes = @(Get-CimInstance Win32_LogicalDisk -Filter 'DriveType=3 OR DriveType=2' -OperationTimeoutSec 5 | Where-Object { $_.Size -gt 0 })
            $response['count'] = [string]$volumes.Count
            for ($i=0; $i -lt $volumes.Count; $i++) {
                $response["volume.$i.name"] = $volumes[$i].DeviceID + ' ' + $volumes[$i].VolumeName
                $response["volume.$i.total"] = [string]$volumes[$i].Size
                $response["volume.$i.free"] = [string]$volumes[$i].FreeSpace
            }
        }
        'sensors' {
            try {
                $engines = @(Get-CimInstance Win32_PerfFormattedData_GPUPerformanceCounters_GPUEngine -OperationTimeoutSec 4 -ErrorAction Stop)
                if ($engines.Count -gt 0) {
                    $loads = @($engines | Group-Object { $_.Name -replace '^pid_[0-9]+_', '' } | ForEach-Object { ($_.Group | Measure-Object UtilizationPercentage -Sum).Sum })
                    $response['gpu'] = [string][Math]::Min(100, ($loads | Measure-Object -Maximum).Maximum)
                }
            } catch { }
            foreach ($namespace in @('root\LibreHardwareMonitor','root\OpenHardwareMonitor')) {
                try {
                    $sensors = @(Get-CimInstance -Namespace $namespace -ClassName Sensor -OperationTimeoutSec 3 -ErrorAction Stop | Where-Object { $_.SensorType -eq 'Temperature' -and $_.Value -gt 0 -and $_.Value -lt 150 })
                    $cpu = $sensors | Where-Object { $_.Identifier -match '/(intelcpu|amdcpu|cpu)/' } | Measure-Object Value -Maximum
                    $gpu = $sensors | Where-Object { $_.Identifier -match '/gpu' } | Measure-Object Value -Maximum
                    if ($null -ne $cpu.Maximum) { $response['cpuTemp'] = ([double]$cpu.Maximum).ToString([cultureinfo]::InvariantCulture) }
                    if ($null -ne $gpu.Maximum) { $response['gpuTemp'] = ([double]$gpu.Maximum).ToString([cultureinfo]::InvariantCulture) }
                } catch { }
            }
        }
        default { throw 'Operacao nao reconhecida.' }
    }
} catch {
    $response['status'] = 'error'
    $response['message'] = $_.Exception.Message
    if ($request['operation'] -notin @('sensors','storage')) { try { Add-Activity ('ERRO: ' + $request['operation'] + ': ' + $_.Exception.Message) } catch { } }
} finally {
    Write-Fields $ResultFile $response
}
