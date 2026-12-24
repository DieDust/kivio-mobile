# In-memory protocol samples only. Never launch Android or persist fake scores.
function Assert-RejectedSample([scriptblock]$Check) {
  $caught = $false
  try { & $Check } catch { $caught = $true }
  if (!$caught) { throw 'A contradictory test report was accepted.' }
}

function Test-BlindReports {
  $run = 'e' * 24
  $sha = 'a' * 64
  $certificate = @('Verifies','Number of signers: 1')
  $current = "V3.0 Signer: certificate SHA-256 digest: $sha"
  $legacy = "Signer #1 certificate SHA-256 digest: $sha"
  foreach ($line in $current,$legacy) {
    $report = $certificate + $line
    Assert-BlindSigner $report $sha.ToUpperInvariant()
    Assert-RejectedSample { Assert-BlindSigner $report ('b' * 64) }
    Assert-RejectedSample { Assert-BlindSigner ($report + $line) $sha }
    Assert-RejectedSample { Assert-BlindSigner ($report -creplace 'signers: 1','signers: 2') $sha }
    Assert-RejectedSample { Assert-BlindSigner ($report -creplace 'certificate','public key') $sha }
    Assert-RejectedSample { Assert-BlindSigner ($report -cnotmatch '^Verifies$') $sha }
  }
  Assert-RejectedSample { Assert-BlindSigner ($certificate + $legacy + $current) $sha }
  Assert-RejectedSample { Assert-BlindSigner ($certificate + ($legacy -creplace '#1','#2')) $sha }
  $expected = @{requests=$sha; frames=@{}}
  $base = @('Verified release SHA-256','INSTRUMENTATION_CODE: -1')
  $cards = @($base + "REQUESTS $sha")
  Assert-BlindResult blind Export $run ($cards + "EXPORTED $run cards=5") $expected
  $keys = @(Get-BlindIds $run 5)
  for ($i=0; $i -lt 5; $i++) {
    $verdict = if ($i -lt 3) { 'choose hit=123,456' } else { 'unknown clear' }
    $cards += "CASE $($keys[$i]) OK decoded=$verdict"
  }
  $cards += "SCORED $run correct=5/5"
  Assert-BlindResult blind Replay $run $cards $expected
  Assert-RejectedSample { Assert-BlindResult blind Replay $run ($cards -creplace $keys[0],$keys[1]) $expected }
  Assert-RejectedSample { Assert-BlindResult blind Replay $run ($cards -creplace ' OK ',' MISS ') $expected }
  Assert-RejectedSample { Assert-BlindResult blind Replay $run ($cards -creplace $sha,('f' * 64)) $expected }

  foreach ($mode in 'Export','Replay') {
    $exporting = $mode -eq 'Export'
    $data = $base + @('Release MlKitInitProvider attached, native=true',
      'INTERACTIVE SUMMARY reads=3/3 verified=3/3 failures=0',
      'INTERACTIVE PASS: 120 checks over 34 trees. No composer or send action.')
    if ($exporting) { $data += @("REQUESTS $sha","EXPORTED $run cards=3") }
    else { $data += "REPLAYED $run correct=3/3" }
    for ($i=0; $i -lt 3; $i++) {
      $key = $keys[$i]
      $look = [int]($exporting -or $i -eq 2)
      $expected.frames[$key] = $sha
      $data += @("FRAME $key $sha","CALLS $key check=1 look=$look unsafe=0","PAYLOAD $key CHECK size=10x15 hints=3 text only")
      if ($i -eq 2) { $data += @("OCR $key lines=4 degraded=0 source=natural-gap","GAP $key absent-in-visible-lines") }
      else { $data += "OCR $key lines=4 degraded=0 source=local" }
      if ($look) {
        $data += @("PAYLOAD $key LOOK size=10x15 hints=3 masked JPEG","MASK $key checked rows=5 hidden group and history")
      }
      if ($exporting) {
        $data += "OK $key (1500ms) query=1 unsafe=0 touches=0 sequence=PASS OCR CHECK LOOK RESAMPLE PASS "
      } else {
        $step = if ($look) { ' LOOK' } else { '' }
        $data += @("MATCH $key text", "REJECTED $key repaint and windows 23 -> 24",
          "CONTACT_HIT $key window=23 own=true other=false","POINT $key 10,12","OPENED $key local verified-title",
          "OK $key (1200ms) query=1 unsafe=0 touches=1 sequence=PASS OCR CHECK$step PASS PASS ")
        if ($look) { $data += "MATCH $key image" }
      }
    }
    Assert-BlindResult interactive $mode $run $data $expected
    Assert-BlindResult interactive $mode $run ($data -creplace 'degraded=0 source=natural-gap','degraded=1 source=masked') $expected
    Assert-RejectedSample { Assert-BlindResult interactive $mode $run ($data + 'INSTRUMENTATION_CODE: -1') $expected }
    Assert-RejectedSample { Assert-BlindResult interactive $mode $run ($data -cnotmatch '^MASK ') $expected }
    Assert-RejectedSample { Assert-BlindResult interactive $mode $run ($data -creplace 'touches=\d','touches=2') $expected }
    if ($exporting) {
      Assert-RejectedSample { Assert-BlindResult interactive Export $run ($data + "POINT $key 10,12") $expected }
    } else {
      Assert-RejectedSample { Assert-BlindResult interactive Replay $run ($data -cnotmatch '^REJECTED ') $expected }
      Assert-RejectedSample { Assert-BlindResult interactive Replay $run ($data -cnotmatch '^OPENED ') $expected }
      Assert-RejectedSample { Assert-BlindResult interactive Replay $run ($data -creplace 'other=false','other=true') $expected }
      Assert-RejectedSample { Assert-BlindResult interactive Replay $run ($data -creplace $sha,('b' * 64)) $expected }
    }
  }
}
Test-BlindReports
