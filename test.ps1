$json = '[{"path":"a","size":10},{"path":"b","size":20}]'
$parsed = $json | ConvertFrom-Json
$manifest = if ($parsed -is [array]) { $parsed } else { @($parsed) }
Write-Host "Manifest count: $($manifest.Count)"
$file = $manifest[0]
Write-Host "File type: $($file.GetType().Name)"
$fileSize = [long]$file.size
Write-Host "FileSize: $fileSize"
