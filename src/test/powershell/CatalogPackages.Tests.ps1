$ErrorActionPreference='Stop'
$repo=[IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..\..'))
$source=Join-Path $repo 'src\main\resources\windows-service.ps1'
$tokens=$null;$errors=$null
$ast=[System.Management.Automation.Language.Parser]::ParseFile($source,[ref]$tokens,[ref]$errors)
if($errors.Count) { throw ($errors.Message -join "`n") }
$utf8=New-Object Text.UTF8Encoding($false)
foreach($node in $ast.FindAll({param($n) $n -is [System.Management.Automation.Language.FunctionDefinitionAst]},$false)) { Invoke-Expression $node.Extent.Text }
function Assert($condition,[string]$message) { if(-not $condition) { throw $message } }
$root=Join-Path $repo ('target\catalog-tests-'+[guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $root | Out-Null
[IO.File]::WriteAllText((Join-Path $root 'driver.cat'),'test-only',$utf8)
$inf=Join-Path $root 'driver.inf'
$script:signature='Valid'
function Get-AuthenticodeSignature { param($LiteralPath) return [pscustomobject]@{Status=$script:signature;SignerCertificate=[pscustomobject]@{Subject='Test signer'}} }
$arch=switch($env:PROCESSOR_ARCHITECTURE){'AMD64'{'amd64'}'ARM64'{'arm64'}default{'x86'}}
$template=@'
[Version]
Class=Biometric
CatalogFile=driver.cat
DriverVer=10/25/2023,3.21.38.800
[Manufacturer]
Vendor=Models,NTARCH.10.0...19041
[Models.NTARCH.10.0...19041]
Device=Install,USB\VID_27C6&PID_538D
'@
$text=$template.Replace('NTARCH','NT'+$arch)
[IO.File]::WriteAllText($inf,$text,$utf8)
$ids=@{'USB\VID_27C6&PID_538D'=$true}
$result=Inf-Compatibility $inf $root $ids
Assert ($result['compatible'] -eq 'True') 'Matching signed driver should be accepted'
Write-Host 'Catalog INF hardware/architecture/signature match: OK'
$wrong=@{'USB\VID_0000&PID_0000'=$true}
Assert ((Inf-Compatibility $inf $root $wrong)['compatible'] -eq 'False') 'Unrelated hardware must be rejected'
$script:signature='NotSigned'
Assert ((Inf-Compatibility $inf $root $ids)['compatible'] -eq 'False') 'Unsigned catalogs must be rejected'
$script:signature='Valid'
[IO.File]::WriteAllText($inf,$text.Replace('Class=Biometric','Class=Firmware'),$utf8)
Assert ((Inf-Compatibility $inf $root $ids)['compatible'] -eq 'False') 'Firmware must be blocked'
[IO.File]::WriteAllText($inf,$text.Replace('19041','99999'),$utf8)
Assert ((Inf-Compatibility $inf $root $ids)['compatible'] -eq 'False') 'Future Windows builds must be rejected'
Write-Host 'Unrelated hardware, missing signatures, firmware and future builds blocked: OK'

[IO.File]::WriteAllText($inf,$text,$utf8)
$state=@{verified='True';problem='0';class='Biometric';currentVersion='3.20.0.0';currentDate='2022-01-01'}
Assert ((Inf-Compatibility $inf $root $ids $state)['action'] -eq 'update') 'Newer exact signed match should be recommended'
$state['currentVersion']='4.0.0.0'
Assert ((Inf-Compatibility $inf $root $ids $state)['action'] -eq 'older') 'Version downgrade must be blocked'
$state['currentVersion']='3.20.0.0';$state['currentDate']='2025-01-01'
Assert ((Inf-Compatibility $inf $root $ids $state)['action'] -eq 'older') 'Date downgrade must be blocked'
$state['currentVersion']='3.21.38.800';$state['currentDate']='2023-10-25'
Assert ((Inf-Compatibility $inf $root $ids $state)['action'] -eq 'current') 'Identical healthy driver must not be proposed'
$state['problem']='22'
Assert ((Inf-Compatibility $inf $root $ids $state)['action'] -eq 'disabled') 'Disabled device must not be proposed'
$state['problem']='28'
Assert ((Inf-Compatibility $inf $root $ids $state)['action'] -eq 'install') 'Missing driver can be installed after exact match'
$state['class']='Net'
Assert ((Inf-Compatibility $inf $root $ids $state)['action'] -eq 'unverified') 'Device class mismatch must be blocked'
$state['class']='Biometric';$state['problem']='0';$state['currentVersion']=''
Assert ((Inf-Compatibility $inf $root $ids $state)['action'] -eq 'unverified') 'Unknown baseline must not permit replacement'
$generic=@{'USB\VID_27C6&PID_538D'='compatible'}
Assert ((Inf-Compatibility $inf $root $generic)['compatible'] -eq 'False') 'Generic compatible IDs must not replace exact hardware identification'
Write-Host 'Recommendation gates: downgrade, current, disabled, class, baseline and generic IDs: OK'
