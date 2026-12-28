# Draait bij het aanmelden op Windows: haalt Tivoli e.d. op als dat de laatste 20 uur nog niet gelukt is.
# (De pc staat 's nachts uit, dus de taak van 05:30 kan dan niet draaien.)
$repo = Join-Path $env:USERPROFILE 'Concerten-pc'
$log  = Join-Path $repo 'tivoli_laatste_run.log'
$cal  = 'C:\Program Files\Calibre2\calibre-debug.exe'
if ((Test-Path $log) -and ((Get-Item $log).LastWriteTime -gt (Get-Date).AddHours(-20))) { exit 0 }
Start-Sleep -Seconds 120      # even wachten tot het netwerk er is
Set-Location $repo
& $cal -e (Join-Path $repo 'tools\tivoli_pc.py') -- $repo *> $log
