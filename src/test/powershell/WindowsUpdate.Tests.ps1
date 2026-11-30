$ErrorActionPreference='Stop'
$repo=[IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..\..'))
$source=Join-Path $repo 'src\main\resources\windows-service.ps1'
$tokens=$null; $errors=$null
$ast=[System.Management.Automation.Language.Parser]::ParseFile($source,[ref]$tokens,[ref]$errors)
if($errors.Count) { throw ($errors.Message -join "`n") }
$utf8=New-Object Text.UTF8Encoding($false)
foreach($node in $ast.FindAll({param($n) $n -is [System.Management.Automation.Language.FunctionDefinitionAst]},$false)) { Invoke-Expression $node.Extent.Text }
function Assert($condition,[string]$message) { if(-not $condition) { throw $message } }
# Todas as dependencias de sistema abaixo sao substituidas: o teste nao instala nada.
function Require-Admin { }
function Add-Activity { param($Message) }
function Get-CimInstance {
  param($ClassName,$OperationTimeoutSec)
  if($ClassName -eq 'Win32_PnPEntity') {
    return @([pscustomobject]@{PNPDeviceID='PCI\OK';Name='Test GPU';HardwareID=@('PCI\VEN_TEST');CompatibleID=@();ConfigManagerErrorCode=0},
             [pscustomobject]@{PNPDeviceID='PCI\MISSING';Name='Test network';HardwareID=@('PCI\VEN_MISSING');CompatibleID=@();ConfigManagerErrorCode=28})
  }
  if($ClassName -eq 'Win32_PnPSignedDriver') { return [pscustomobject]@{DeviceID='PCI\OK';DriverVersion='1.2.3.4'} }
  throw 'Unexpected inventory query'
}
$script:offer=[pscustomobject]@{
 DriverHardwareID='PCI\VEN_TEST';DriverModel='Test GPU';Title='Test driver - 2.3.4.5';EulaAccepted=$true;EulaText='Test license'
 Identity=[pscustomobject]@{UpdateID='12345678-1234-1234-1234-123456789012';RevisionNumber=1}
 InstallationBehavior=[pscustomobject]@{CanRequestUserInput=$false}
}
$script:offers=New-Object Collections.ArrayList; $null=$script:offers.Add($script:offer)
$script:offline=$false
$script:searcher=New-Object PSObject -Property @{Online=$false}
$script:searcher | Add-Member ScriptMethod Search { param($Criteria) if($script:offline) { throw 'Test network unavailable' }; return [pscustomobject]@{ResultCode=2;Updates=$script:offers} }
$script:installer=New-Object PSObject -Property @{Updates=$null;IsBusy=$false;RebootRequiredBeforeInstallation=$false}
$script:installer | Add-Member ScriptMethod Install { throw 'Actual installation must never be invoked by tests' }
$script:session=New-Object PSObject
$script:session | Add-Member ScriptMethod CreateUpdateSearcher { return $script:searcher }
$script:session | Add-Member ScriptMethod CreateUpdateInstaller { return $script:installer }
$script:session | Add-Member ScriptMethod CreateUpdateDownloader { throw 'Download must not start when protection fails' }
function New-UpdateSession { return $script:session }
function New-UpdateCollection { return ,(New-Object Collections.ArrayList) }
$response=@{}
Scan-Drivers
Assert ($response['inventoryCount'] -eq '2') 'Inventory must use detected devices'
Assert ($response['missingCount'] -eq '1') 'Missing count must use actual device error code'
Assert ($response['updateCount'] -eq '1') 'Only the offered driver must be listed'
Assert ($response['count'] -eq '2') 'Unmatched missing device must remain visible'
Assert ($response['driver.0.current'] -eq '1.2.3.4') 'Installed version must come from inventory'
Assert ($response['driver.0.available'] -eq '2.3.4.5') 'Available version must come from the update offer'
Write-Host 'Real-inventory mapping and update identity: OK'
$script:offer | Add-Member NoteProperty DriverClass 'Firmware'
$response=@{}; Scan-Drivers
Assert ($response['driver.0.key'] -eq '' -and $response['updateCount'] -eq '0') 'Firmware must be excluded from driver installation'
$script:offer.DriverClass='Display'
Write-Host 'Firmware separation: OK'
$script:offline=$true; $response=@{}
Scan-Drivers
Assert ($response['wuState'] -eq 'unavailable') 'Network failure must be visible'
Assert ($response['inventoryCount'] -eq '2' -and $response['missingCount'] -eq '1') 'Offline scan must preserve local inventory'
Assert ($response['updateCount'] -eq '0') 'Offline scan must not invent offers'
Write-Host 'Offline inventory preservation: OK'
$script:offline=$false
$script:offer.EulaAccepted=$false
$request=@{updates='12345678-1234-1234-1234-123456789012:1|invalid';acceptLicenses='false'}
$blocked=$false
try { Install-UpdateDrivers } catch { $blocked=$_.Exception.Message -match 'licenca' }
Assert $blocked 'Unaccepted license must block installation'
Write-Host 'License confirmation gate: OK'
function Export-Packages { param($Folder,$AllowEmpty) return @{} }
function Compress-Package { param($Folder,$Destination) }
function New-VerifiedPoint { param($Description) throw 'PROTECTION_UNAVAILABLE' }
$script:offer.EulaAccepted=$true
$request=@{updates='12345678-1234-1234-1234-123456789012:1|';acceptLicenses='false';safetyRoot=(Join-Path $repo 'target\native-test-fixtures')}
$blocked=$false
try { Install-UpdateDrivers } catch { $blocked=$_.Exception.Message -match 'PROTECTION_UNAVAILABLE' }
Assert $blocked 'Missing restore point must block download and installation'
Write-Host 'Backup/restore-point fail-closed gate: OK'
$script:events=New-Object Collections.Generic.List[string]
function Export-Packages { param($Folder,$AllowEmpty) $script:events.Add('backup'); return @{} }
function Compress-Package { param($Folder,$Destination) $script:events.Add('archive') }
function New-VerifiedPoint { param($Description) $script:events.Add('point'); return [pscustomobject]@{SequenceNumber=15} }
$script:offer | Add-Member NoteProperty IsDownloaded $false
$script:downloader=New-Object PSObject -Property @{Updates=$null}
$script:downloader | Add-Member ScriptMethod Download { $script:events.Add('download'); foreach($update in $this.Updates) { $update.IsDownloaded=$true }; return [pscustomobject]@{ResultCode=2} }
$script:session | Add-Member ScriptMethod CreateUpdateDownloader { return $script:downloader } -Force
$script:installer | Add-Member NoteProperty AllowSourcePrompts $false
$script:installer | Add-Member ScriptMethod Install {
  $script:events.Add('install')
  $result=New-Object PSObject -Property @{RebootRequired=$false}
  $result | Add-Member ScriptMethod GetUpdateResult { param($Index) return [pscustomobject]@{ResultCode=2;HResult=0} }
  return $result
} -Force
$response=@{}
Install-UpdateDrivers
Assert (($script:events -join ',') -eq 'backup,archive,point,download,install') 'Protection must finish before any download/install call'
Assert ($response['installed.0.code'] -eq '2') 'Individual update result must be retained'
Write-Host 'Protected download/install order and per-package result: OK'

$script:offline=$false;$script:offer.DriverHardwareID='USB\NOT_CONNECTED'
$response=@{};Scan-Drivers
Assert ($response['count'] -eq '2' -and $response['updateCount'] -eq '0') 'Offers for disconnected devices must not be recommended'
$script:offer.DriverHardwareID='PCI\VEN_TEST'
$null=$script:offers.Add($script:offer)
$response=@{};Scan-Drivers
Assert ($response['count'] -eq '2' -and $response['updateCount'] -eq '0') 'Multiple offers for one device must not be selected arbitrarily'
Write-Host 'Disconnected device and ambiguous offer gates: OK'
