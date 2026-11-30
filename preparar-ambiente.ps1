$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
$projectRoot = [IO.Path]::GetFullPath($PSScriptRoot)
Set-Location -LiteralPath $projectRoot
$downloads = Join-Path $projectRoot '.downloads'
$toolsRoot = Join-Path $projectRoot '.tools'
New-Item -ItemType Directory -Force -Path $downloads, $toolsRoot | Out-Null

function Get-VerifiedArchive {
    param([string]$Url, [string]$Path, [string]$Hash, [string]$Algorithm)
    if (Test-Path -LiteralPath $Path) {
        if ((Get-FileHash -LiteralPath $Path -Algorithm $Algorithm).Hash -ieq $Hash) { return }
    }
    Write-Host "Baixando: $Url"
    Invoke-WebRequest -UseBasicParsing -Uri $Url -OutFile $Path
    if ((Get-FileHash -LiteralPath $Path -Algorithm $Algorithm).Hash -ine $Hash) {
        throw "A verificacao de integridade falhou: $Path. O arquivo nao sera executado."
    }
}

Write-Host 'Preparando Java e Maven portateis dentro desta pasta...'
$javaDir = Join-Path $toolsRoot 'java'
$mavenDir = Join-Path $toolsRoot 'maven'
$jdk = Get-ChildItem -LiteralPath $javaDir -Directory -ErrorAction SilentlyContinue |
    Where-Object { Test-Path -LiteralPath (Join-Path $_.FullName 'bin\javac.exe') } | Select-Object -First 1
if (-not $jdk) {
    $release = Invoke-RestMethod -Uri 'https://api.adoptium.net/v3/assets/latest/21/hotspot?architecture=x64&image_type=jdk&os=windows'
    $package = $release[0].binary.package
    $archive = Join-Path $downloads 'java-21-windows-x64.zip'
    Get-VerifiedArchive -Url $package.link -Path $archive -Hash $package.checksum -Algorithm 'SHA256'
    Expand-Archive -LiteralPath $archive -DestinationPath $javaDir -Force
    $jdk = Get-ChildItem -LiteralPath $javaDir -Directory | Where-Object { Test-Path -LiteralPath (Join-Path $_.FullName 'bin\javac.exe') } | Select-Object -First 1
}
if (-not $jdk) { throw 'Nao foi possivel preparar o JDK 21.' }

$mavenVersion = '3.9.9'
$mavenHome = Join-Path $mavenDir "apache-maven-$mavenVersion"
$mvn = Join-Path $mavenHome 'bin\mvn.cmd'
if (-not (Test-Path -LiteralPath $mvn)) {
    $base = "https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/$mavenVersion/apache-maven-$mavenVersion-bin.zip"
    $checksum = (Invoke-WebRequest -UseBasicParsing -Uri "$base.sha512").Content
    if ($checksum -is [byte[]]) { $checksum = [Text.Encoding]::ASCII.GetString($checksum) }
    $hash = ($checksum.Trim() -split '\s+')[0]
    $archive = Join-Path $downloads "apache-maven-$mavenVersion-bin.zip"
    Get-VerifiedArchive -Url $base -Path $archive -Hash $hash -Algorithm 'SHA512'
    Expand-Archive -LiteralPath $archive -DestinationPath $mavenDir -Force
}

$env:JAVA_HOME = $jdk.FullName
$env:PATH = "$(Join-Path $jdk.FullName 'bin');$env:PATH"
Write-Host 'Compilando a interface e baixando o JavaFX...'
& $mvn "-Dmaven.repo.local=$projectRoot\.m2" --batch-mode package
if ($LASTEXITCODE -ne 0) { throw 'A compilacao falhou. Consulte as mensagens acima.' }
$nativeTests = Join-Path $projectRoot 'src\test\powershell\WindowsUpdate.Tests.ps1'
if (Test-Path -LiteralPath $nativeTests) {
    & "$env:SystemRoot\System32\WindowsPowerShell\v1.0\powershell.exe" -NoLogo -NoProfile -ExecutionPolicy Bypass -File $nativeTests
    if ($LASTEXITCODE -ne 0) { throw 'Os testes da integracao Windows Update falharam.' }
}
$catalogTests=Join-Path $projectRoot 'src\test\powershell\CatalogPackages.Tests.ps1'
if(Test-Path -LiteralPath $catalogTests) {
    & "$env:SystemRoot\System32\WindowsPowerShell\v1.0\powershell.exe" -NoLogo -NoProfile -ExecutionPolicy Bypass -File $catalogTests
    if($LASTEXITCODE -ne 0) { throw 'Os testes de compatibilidade do catalogo falharam.' }
}
$runtimeDir = Join-Path $projectRoot '.runtime\javafx'
New-Item -ItemType Directory -Force -Path $runtimeDir | Out-Null
foreach ($module in @('base', 'graphics', 'controls')) {
    $artifact = "javafx-$module"
    $library = Join-Path $projectRoot ".m2\org\openjfx\$artifact\21.0.5\$artifact-21.0.5-win.jar"
    if (-not (Test-Path -LiteralPath $library)) { throw "Biblioteca JavaFX ausente: $library" }
    Copy-Item -LiteralPath $library -Destination $runtimeDir -Force
}
Write-Host 'Tudo pronto! Abra iniciar-infinitydesk.cmd. A interface funciona sem internet depois desta preparacao.' -ForegroundColor Green
