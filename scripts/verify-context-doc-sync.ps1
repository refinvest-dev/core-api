[CmdletBinding()]
param(
    [string]$ContextPath = (Join-Path $PSScriptRoot '../../../context')
)

$ErrorActionPreference = 'Stop'

$corePath = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$resolvedContextPath = (Resolve-Path -LiteralPath $ContextPath).Path

$snapshots = @(
    [pscustomobject]@{ Source = 'AI_AGENT.md'; Snapshot = 'docs/AI_AGENT.md' }
)

# Return 'docs/...' paths, keeping the subfolders that Context uses.
function Get-DocumentPaths {
    param([Parameter(Mandatory = $true)][string]$Root)

    $docsPath = (Get-Item -LiteralPath (Join-Path $Root 'docs')).FullName
    Get-ChildItem -LiteralPath $docsPath -Filter '*.md' -File -Recurse |
        ForEach-Object { 'docs' + $_.FullName.Substring($docsPath.Length).Replace('\', '/') } |
        Sort-Object
}

foreach ($relativePath in @(Get-DocumentPaths -Root $resolvedContextPath)) {
    $snapshots += [pscustomobject]@{ Source = $relativePath; Snapshot = $relativePath }
}

function Get-NormalizedContent {
    param([Parameter(Mandatory = $true)][string]$Path)

    return [System.IO.File]::ReadAllText($Path).Replace("`r`n", "`n")
}

$failures = @()
foreach ($mapping in $snapshots) {
    $sourcePath = Join-Path $resolvedContextPath $mapping.Source
    $snapshotPath = Join-Path $corePath $mapping.Snapshot

    if (-not (Test-Path -LiteralPath $sourcePath -PathType Leaf)) {
        $failures += "missing context source: $($mapping.Source)"
        continue
    }

    if (-not (Test-Path -LiteralPath $snapshotPath -PathType Leaf)) {
        $failures += "missing Core snapshot: $($mapping.Snapshot)"
        continue
    }

    $sourceContent = Get-NormalizedContent -Path $sourcePath
    $snapshotContent = Get-NormalizedContent -Path $snapshotPath
    if ($sourceContent -cne $snapshotContent) {
        $failures += "content mismatch: $($mapping.Source) -> $($mapping.Snapshot)"
    }
}

$expectedSnapshots = @($snapshots | ForEach-Object { $_.Snapshot })
$coreLocalDocs = @('docs/README.md', 'docs/GIT_WORKFLOW.md')
foreach ($relativePath in @(Get-DocumentPaths -Root $corePath)) {
    if (($relativePath -notin $expectedSnapshots) -and ($relativePath -notin $coreLocalDocs)) {
        $failures += "unexpected Core snapshot without context source: $relativePath"
    }
}

if ($failures.Count -gt 0) {
    Write-Error ("Context document snapshot verification failed:`n- " + ($failures -join "`n- "))
}

Write-Host "Context document snapshots are synchronized ($($snapshots.Count) files)."
