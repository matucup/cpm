# Memotret seluruh layar Windows, untuk melihat jendela yang muncul di luar browser. Pemakaian: layar.ps1 <file.png>
param([string]$Tujuan)
Add-Type -AssemblyName System.Windows.Forms, System.Drawing
$layar = [System.Windows.Forms.Screen]::PrimaryScreen.Bounds
$gambar = New-Object System.Drawing.Bitmap $layar.Width, $layar.Height
[System.Drawing.Graphics]::FromImage($gambar).CopyFromScreen($layar.Location, [System.Drawing.Point]::Empty, $layar.Size)
$gambar.Save((Join-Path (Get-Location) $Tujuan))
