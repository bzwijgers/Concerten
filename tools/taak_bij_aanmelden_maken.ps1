# Maakt eenmalig een Windows-taak die tivoli_bij_aanmelden.ps1 draait zodra jij je aanmeldt.
$repo = Join-Path $env:USERPROFILE 'Concerten-pc'
$ps1  = Join-Path $repo 'tools\tivoli_bij_aanmelden.ps1'
$arg  = '-NoProfile -WindowStyle Hidden -ExecutionPolicy Bypass -File "' + $ps1 + '"'
$action   = New-ScheduledTaskAction -Execute 'powershell.exe' -Argument $arg -WorkingDirectory $repo
$trigger  = New-ScheduledTaskTrigger -AtLogOn -User $env:USERNAME
$settings = New-ScheduledTaskSettingsSet -StartWhenAvailable -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -ExecutionTimeLimit (New-TimeSpan -Hours 1)
Register-ScheduledTask -TaskName 'Concertagenda Tivoli bij aanzetten' -Action $action -Trigger $trigger -Settings $settings `
  -Description 'Haalt het concertprogramma op zodra de pc aangaat (als dat vandaag nog niet gelukt is).' -Force | Out-Null
Write-Host 'Taak "Concertagenda Tivoli bij aanzetten" is aangemaakt.'
