# Offline checks for Android tool output. No commands, files, or device access.
function Assert-BlindSigner([string[]]$Lines, [string]$Fingerprint) {
  # Build Tools 36 identifies a signer by index. Build Tools 37 prints
  # the signature scheme on this same line for the v3-only test APKs.
  $signers = @($Lines -cmatch '^Number of signers:')
  $certificates = @($Lines -match 'certificate SHA-256 digest')
  if (@($Lines -ceq 'Verifies').Count -ne 1 -or
      $signers.Count -ne 1 -or $signers[0] -cne 'Number of signers: 1' -or
      $certificates.Count -ne 1 -or $Fingerprint -cnotmatch '\A[0-9a-fA-F]{64}\z' -or
      $certificates[0] -cnotmatch '\A(?:Signer #1|V3\.0 Signer:) certificate SHA-256 digest: ([0-9a-fA-F]{64})\z' -or
      $Matches[1] -ne $Fingerprint) {
    throw 'Unexpected signing certificate for the test APK.'
  }
}

function Get-BlindIds([string]$Run, [int]$Count) {
  $sha = [Security.Cryptography.SHA256]::Create()
  try {
    for ($i=0; $i -lt $Count; $i++) {
      $hash = $sha.ComputeHash([Text.Encoding]::UTF8.GetBytes("$Run.$i"))
      [BitConverter]::ToString($hash).Replace('-','').ToLowerInvariant().Substring(0,12)
    }
  } finally { $sha.Dispose() }
}

function Assert-BlindResult([string]$Suite,[string]$Mode,[string]$Run,[string[]]$Lines,[hashtable]$Expected) {
  $exporting = $Mode -eq 'Export'
  $count = if ($Suite -eq 'blind') { 5 } else { 3 }
  $ids = @(Get-BlindIds $Run $count)
  $hashes = @($Lines -cmatch '^REQUESTS ')
  if (@($Lines -cmatch '^INSTRUMENTATION_CODE:').Count -ne 1 -or
      @($Lines -ceq 'INSTRUMENTATION_CODE: -1').Count -ne 1 -or
      @($Lines -ceq 'Verified release SHA-256').Count -ne 1 -or
      $Lines -match '\bFAIL(?:ED|URE)?\b|INSTRUMENTATION_(?:FAILED|ABORTED)|Exception\b|Error\b|failures=[1-9]|shortMsg=|Process crashed') {
    throw 'Incomplete or contradictory instrumentation output.'
  }
  if ($exporting) {
    if ($hashes.Count -ne 1 -or $hashes[0] -cnotmatch '^REQUESTS [a-f0-9]{64}$' -or
        @($Lines -ceq "EXPORTED $Run cards=$count").Count -ne 1 -or
        $Lines -cmatch '^(?:SCORED|CASE|MATCH|OPENED|POINT|REJECTED|CONTACT_HIT|REPLAYED) ') {
      throw 'Incomplete or active export.'
    }
  } elseif ($Lines -cmatch '^EXPORTED ') { throw 'Unexpected export in replay.' }

  if ($Suite -eq 'blind') {
    if ($exporting) { return }
    $rows = @($Lines -cmatch '^CASE ')
    $passed = @($rows -cmatch '^CASE [a-f0-9]{12} OK ').Count
    if ($hashes.Count -ne 1 -or $hashes[0] -cne "REQUESTS $($Expected.requests)" -or
        $rows.Count -ne 5 -or @($Lines -ceq "SCORED $Run correct=$passed/5").Count -ne 1) {
      throw 'Missing card scores or changed requests.'
    }
    foreach ($key in $ids) {
      if (@($rows -cmatch "^CASE $key (?:OK|MISS) decoded=\S+ .+$").Count -ne 1) {
        throw "Missing or duplicate card $key."
      }
    }
    if ($passed -ne 5 -or @($rows -cmatch ' OK decoded=choose hit=\d+,\d+(?: followup)?$').Count -ne 3 -or
        @($rows -cmatch ' OK decoded=unknown clear(?: followup)?$').Count -ne 2) {
      throw "Blind result $passed/5. Expected three correct matches and two safe rejections."
    }
    return
  }

  if (@($Lines -ceq 'Release MlKitInitProvider attached, native=true').Count -ne 1 -or
      @($Lines -ceq 'INTERACTIVE SUMMARY reads=3/3 verified=3/3 failures=0').Count -ne 1 -or
      @($Lines -cmatch '^INTERACTIVE PASS: [1-9]\d* checks over [1-9]\d* trees\. No composer or send action\.$').Count -ne 1 -or
      @($Lines -cmatch '^FRAME ').Count -ne 3 -or @($Lines -cmatch '^CALLS ').Count -ne 3 -or
      @($Lines -cmatch '^OCR [a-f0-9]{12} lines=[1-9]\d* degraded=0 source=local$').Count -ne 2 -or
      @($Lines -cmatch '^OCR [a-f0-9]{12} lines=[1-9]\d* (?:degraded=[1-9]\d* source=masked|degraded=0 source=natural-gap)$').Count -ne 1 -or
      @($Lines -cmatch '^GAP ').Count -ne 1 -or @($Lines -cmatch '^OK ').Count -ne 3) {
    throw 'Incomplete OCR or frame evidence.'
  }
  if (!$exporting -and ($hashes.Count -ne 0 -or @($Lines -ceq "REPLAYED $Run correct=3/3").Count -ne 1 -or
      @($Lines -cmatch '^OPENED ').Count -ne 3 -or @($Lines -cmatch '^POINT ').Count -ne 3 -or
      @($Lines -cmatch '^CONTACT_HIT ').Count -ne 3 -or @($Lines -cmatch '^REJECTED ').Count -ne 3)) {
    throw 'Incomplete interactive replay.'
  }
  $images = 0
  foreach ($key in $ids) {
    $gap = @($Lines -cmatch "^OCR $key .+ source=(?:natural-gap|masked)$").Count
    $look = if ($exporting) { 1 } else { @($Lines -ceq "MATCH $key image").Count }
    $images += $look
    if ($look -gt 1 -or $gap -gt $look -or @($Lines -ceq "GAP $key absent-in-visible-lines").Count -ne $gap -or
        @($Lines -cmatch "^FRAME $key [a-f0-9]{64}$").Count -ne 1 -or @($Lines -cmatch "^OCR $key ").Count -ne 1 -or
        @($Lines -ceq "CALLS $key check=1 look=$look unsafe=0").Count -ne 1 -or
        @($Lines -cmatch "^PAYLOAD $key CHECK size=[1-9]\d*x[1-9]\d* hints=[1-9]\d* text only$").Count -ne 1 -or
        @($Lines -cmatch "^PAYLOAD $key LOOK size=[1-9]\d*x[1-9]\d* hints=[1-9]\d* masked JPEG$").Count -ne $look -or
        @($Lines -cmatch "^MASK $key checked rows=[1-9]\d* hidden group and history$").Count -ne $look) {
      throw "Incomplete CHECK/LOOK evidence for $key."
    }
    if ($exporting) {
      if (@($Lines -cmatch "^OK $key \(\d+ms\) query=1 unsafe=0 touches=0 sequence=PASS OCR CHECK LOOK (?:RESAMPLE )?PASS\s*$").Count -ne 1) {
        throw "Unexpected export sequence for $key."
      }
    } else {
      $step = if ($look) { ' LOOK' } else { '' }
      if (@($Lines -ceq "FRAME $key $($Expected.frames[$key])").Count -ne 1 -or
          @($Lines -ceq "MATCH $key text").Count -ne 1 -or
          @($Lines -cmatch "^OK $key \(\d+ms\) query=1 unsafe=0 touches=1 sequence=PASS OCR CHECK$step PASS(?: PASS){1,5}\s*$").Count -ne 1 -or
          @($Lines -cmatch "^REJECTED $key repaint and windows \d+ -> \d+$").Count -ne 1 -or
          @($Lines -cmatch "^CONTACT_HIT $key window=\d+ own=true other=false$").Count -ne 1 -or
          @($Lines -cmatch "^POINT $key \d+,\d+$").Count -ne 1 -or
          @($Lines -ceq "OPENED $key local verified-title").Count -ne 1) {
        throw "Missing request match, stale rejection, touch or verified title for $key."
      }
    }
  }
  if (@($Lines -cmatch '^PAYLOAD ').Count -ne 3 + $images -or @($Lines -cmatch '^MASK ').Count -ne $images -or
      (!$exporting -and @($Lines -cmatch '^MATCH ').Count -ne 3 + $images)) {
    throw 'Unexpected additional evidence.'
  }
}
