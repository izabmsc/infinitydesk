$ErrorActionPreference='Stop'
$projectRoot=[IO.Path]::GetFullPath($PSScriptRoot)
$version=([xml](Get-Content -LiteralPath (Join-Path $projectRoot 'pom.xml') -Raw)).project.version
Set-Location -LiteralPath $projectRoot
$previousData=Join-Path $projectRoot '.runtime'
$previousPointer=Join-Path $previousData 'executavel.txt'
if(Test-Path -LiteralPath $previousPointer) {
    $previousExe=[IO.Path]::GetFullPath([IO.File]::ReadAllText($previousPointer).Trim())
    $distRoot=[IO.Path]::GetFullPath((Join-Path $projectRoot 'dist')).TrimEnd('\')+'\'
    if($previousExe.StartsWith($distRoot,[StringComparison]::OrdinalIgnoreCase)) {
        $candidate=Join-Path (Split-Path -Parent $previousExe) 'data'
        if(Test-Path -LiteralPath $candidate -PathType Container) { $previousData=$candidate }
    }
}
$jdk=Get-ChildItem -LiteralPath (Join-Path $projectRoot '.tools\java') -Directory | Where-Object { Test-Path -LiteralPath (Join-Path $_.FullName 'bin\jpackage.exe') } | Select-Object -First 1
if(-not $jdk) { throw 'Execute preparar-ambiente.cmd antes de gerar o executavel.' }
$build=Join-Path $projectRoot ('.build\release-'+[guid]::NewGuid().ToString('N'))
$inputDir=Join-Path $build 'input'
$lib=Join-Path $inputDir 'lib'
New-Item -ItemType Directory -Path $lib -Force | Out-Null
$jarName="infinitydesk-$version.jar"
$jar=Join-Path $projectRoot ('target\'+$jarName)
if(-not (Test-Path -LiteralPath $jar)) { throw 'Compile o aplicativo executando preparar-ambiente.cmd.' }
Copy-Item -LiteralPath $jar -Destination $inputDir
Get-ChildItem -LiteralPath (Join-Path $projectRoot '.runtime\javafx') -Filter '*-win.jar' | Copy-Item -Destination $lib
$icon=Join-Path $build 'infinitydesk.ico'
& (Join-Path $jdk.FullName 'bin\java.exe') (Join-Path $projectRoot 'tools\IconMaker.java') $icon
if($LASTEXITCODE -ne 0) { throw 'Nao foi possivel criar o icone.' }
$runtime=Join-Path $build 'runtime'
Write-Host 'Gerando o Java portatil do aplicativo...'
& (Join-Path $jdk.FullName 'bin\jlink.exe') --add-modules java.base,java.desktop,java.management,jdk.management,jdk.unsupported,java.xml,java.logging,java.naming,java.net.http,jdk.crypto.ec,jdk.crypto.mscapi,jdk.charsets,java.prefs,jdk.localedata --strip-debug --no-header-files --no-man-pages --output $runtime
if($LASTEXITCODE -ne 0) { throw 'Falha ao gerar o runtime.' }
$destination=Join-Path $projectRoot ('dist\InfinityDesk-'+$version)
if(Test-Path -LiteralPath $destination) { $destination += '-'+(Get-Date -Format 'yyyyMMdd-HHmmss') }
Write-Host 'Gerando InfinityDesk.exe...'
& (Join-Path $jdk.FullName 'bin\jpackage.exe') --type app-image --name InfinityDesk --app-version $version --vendor InfinityDesk --description 'Gerenciador de drivers para Windows' --input $inputDir --main-jar $jarName --main-class br.com.infinitydesk.Launcher --runtime-image $runtime --dest $destination --icon $icon --java-options '--module-path=$APPDIR/lib' --java-options '--add-modules=javafx.controls,jdk.management,java.net.http' --java-options '-Dinfinitydesk.data=$APPDIR/../data'
if($LASTEXITCODE -ne 0) { throw 'Falha ao gerar o executavel nativo.' }
$appFolder=Join-Path $destination 'InfinityDesk'
$data=Join-Path $appFolder 'data'
New-Item -ItemType Directory -Path $data -Force | Out-Null
# Preserva somente as preferencias e o historico locais nesta copia destinada ao proprio usuario.
foreach($name in @('preferences.properties','history.tsv')) {
    $existing=Join-Path $previousData $name
    if(Test-Path -LiteralPath $existing) { Copy-Item -LiteralPath $existing -Destination (Join-Path $data $name) }
}
$exe=Join-Path $appFolder 'InfinityDesk.exe'
$shell=New-Object -ComObject WScript.Shell
$shortcut=$shell.CreateShortcut((Join-Path $projectRoot 'Abrir InfinityDesk.lnk'))
$shortcut.TargetPath=$exe; $shortcut.WorkingDirectory=$appFolder; $shortcut.IconLocation=$exe; $shortcut.Save()
[IO.File]::WriteAllText((Join-Path $projectRoot '.runtime\executavel.txt'),$exe)
Write-Host ('Executavel pronto: '+$exe) -ForegroundColor Green
Write-Host 'Mantenha a pasta InfinityDesk inteira: ela inclui o Java e as bibliotecas do programa.'
