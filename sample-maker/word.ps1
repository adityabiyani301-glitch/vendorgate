# Opens each web page in Microsoft Word and saves it as a real .docx file. One "page|docx" per line.
param([string]$List)
$word = New-Object -ComObject Word.Application
$word.Visible = $false
$word.DisplayAlerts = 0
try {
  foreach ($line in Get-Content -Encoding utf8 $List) {
    $from, $to = $line.Trim([char]0xFEFF) -split '\|'
    $doc = $word.Documents.Open($from, $false, $true)
    foreach ($p in @($doc.InlineShapes)) { if ($p.LinkFormat) { $p.LinkFormat.SavePictureWithDocument = $true; $p.LinkFormat.BreakLink() } }
    $doc.SaveAs2($to, 16)
    $doc.Close($false)
  }
} finally { $word.Quit() }
