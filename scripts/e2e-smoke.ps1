param(
    [string]$ApiBaseUrl = "http://localhost:8080",
    [string]$Username = "admin",
    [string]$Password = "admin",
    [string]$ManifestPath = "modules/platform-api/src/main/resources/manifests/echo-rest.json",
    [int]$TimeoutSeconds = 120,
    [int]$PollIntervalSeconds = 2
)

$ErrorActionPreference = "Stop"

function Invoke-PlatformApi {
    param(
        [Parameter(Mandatory = $true)][string]$Method,
        [Parameter(Mandatory = $true)][string]$Path,
        [object]$Body,
        [string]$Token
    )

    $headers = @{}
    if ($Token) {
        $headers["Authorization"] = "Bearer $Token"
    }

    $parameters = @{
        Method = $Method
        Uri = "$ApiBaseUrl$Path"
        Headers = $headers
    }

    if ($null -ne $Body) {
        $parameters["ContentType"] = "application/json"
        $parameters["Body"] = ($Body | ConvertTo-Json -Depth 50)
    }

    Invoke-RestMethod @parameters
}

function Get-PipelineStatus {
    param(
        [Parameter(Mandatory = $true)][string]$ConnectorId,
        [Parameter(Mandatory = $true)][string]$Token
    )

    Invoke-PlatformApi -Method "GET" -Path "/api/connectors/$ConnectorId/pipeline" -Token $Token
}

function Wait-PipelineStatus {
    param(
        [Parameter(Mandatory = $true)][string]$ConnectorId,
        [Parameter(Mandatory = $true)][string]$Token,
        [Parameter(Mandatory = $true)][string[]]$ExpectedStatuses,
        [Parameter(Mandatory = $true)][string]$Phase
    )

    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    $seen = New-Object System.Collections.Generic.List[string]

    while ((Get-Date) -lt $deadline) {
        $pipeline = Get-PipelineStatus -ConnectorId $ConnectorId -Token $Token
        $statusLine = "{0:o} status={1} stage={2}" -f (Get-Date), $pipeline.status, $pipeline.currentStage
        $seen.Add($statusLine)
        Write-Host $statusLine

        if ($ExpectedStatuses -contains $pipeline.status) {
            return $pipeline
        }

        if ($pipeline.status -eq "FAILED") {
            throw "Pipeline failed while waiting for $Phase. History:`n$($seen -join "`n")"
        }

        Start-Sleep -Seconds $PollIntervalSeconds
    }

    throw "Timed out after ${TimeoutSeconds}s waiting for $Phase ($($ExpectedStatuses -join ', ')). History:`n$($seen -join "`n")"
}

function Get-StageStatus {
    param(
        [Parameter(Mandatory = $true)][object]$Pipeline,
        [Parameter(Mandatory = $true)][string]$Name
    )

    $stage = @($Pipeline.stages | Where-Object { $_.name -eq $Name } | Select-Object -First 1)
    if ($stage.Count -eq 0) {
        return $null
    }

    return $stage[0].status
}

function Format-StageStatuses {
    param(
        [Parameter(Mandatory = $true)][object]$Pipeline
    )

    return (@($Pipeline.stages) | ForEach-Object { "$($_.name)=$($_.status)" }) -join ", "
}

function Wait-DeploymentCompletion {
    param(
        [Parameter(Mandatory = $true)][string]$ConnectorId,
        [Parameter(Mandatory = $true)][string]$Token
    )

    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    $seen = New-Object System.Collections.Generic.List[string]

    while ((Get-Date) -lt $deadline) {
        $pipeline = Get-PipelineStatus -ConnectorId $ConnectorId -Token $Token
        $deployStatus = Get-StageStatus -Pipeline $pipeline -Name "DEPLOY"
        $runningStatus = Get-StageStatus -Pipeline $pipeline -Name "RUNNING"
        $stageStatuses = Format-StageStatuses -Pipeline $pipeline
        $statusLine = "{0:o} status={1} stage={2} deploy={3} running={4} stages=[{5}]" -f `
            (Get-Date), $pipeline.status, $pipeline.currentStage, $deployStatus, $runningStatus, $stageStatuses
        $seen.Add($statusLine)
        Write-Host $statusLine

        if ($pipeline.status -eq "SUCCESS" -or $deployStatus -eq "SUCCESS" -or $runningStatus -eq "SUCCESS") {
            return $pipeline
        }

        if ($pipeline.status -eq "FAILED" -or $deployStatus -eq "FAILED" -or $runningStatus -eq "FAILED") {
            throw "Pipeline failed while waiting for deploy completion. History:`n$($seen -join "`n")"
        }

        Start-Sleep -Seconds $PollIntervalSeconds
    }

    throw "Timed out after ${TimeoutSeconds}s waiting for deploy completion after approval. RUNNING alone is not success. History:`n$($seen -join "`n")"
}

function Wait-Login {
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    $lastError = $null

    while ((Get-Date) -lt $deadline) {
        try {
            return Invoke-PlatformApi -Method "POST" -Path "/api/auth/login" -Body @{
                username = $Username
                password = $Password
            }
        } catch {
            $lastError = $_.Exception.Message
            Write-Host "API not ready yet: $lastError"
            Start-Sleep -Seconds $PollIntervalSeconds
        }
    }

    throw "Timed out after ${TimeoutSeconds}s waiting for login endpoint at $ApiBaseUrl. Last error: $lastError"
}

if (-not (Test-Path $ManifestPath)) {
    throw "Manifest file not found: $ManifestPath"
}

Write-Host "Logging in to $ApiBaseUrl as $Username"
$login = Wait-Login
$token = $login.accessToken
if (-not $token) {
    throw "Login response did not include accessToken"
}

$manifest = Get-Content -Raw -Path $ManifestPath | ConvertFrom-Json
$connectorName = if ($manifest.name) { $manifest.name } else { "Smoke Connector" }

Write-Host "Creating connector from $ManifestPath"
$connector = Invoke-PlatformApi -Method "POST" -Path "/api/connectors" -Token $token -Body @{
    name = "$connectorName Smoke $(Get-Date -Format 'yyyyMMddHHmmss')"
    manifest = $manifest
}
$connectorId = $connector.id
if (-not $connectorId) {
    throw "Create connector response did not include id"
}

Write-Host "Starting pipeline for connector $connectorId"
$start = Invoke-PlatformApi -Method "POST" -Path "/api/connectors/$connectorId/pipeline/start" -Token $token
$executionId = $start.executionId
if (-not $executionId) {
    throw "Start pipeline response did not include executionId"
}

Write-Host "Waiting for WAITING_APPROVAL on execution $executionId"
$waiting = Wait-PipelineStatus -ConnectorId $connectorId -Token $token -ExpectedStatuses @("WAITING_APPROVAL") -Phase "approval gate"
Write-Host "Reached $($waiting.status); approving execution $executionId"

Invoke-PlatformApi -Method "POST" -Path "/api/connectors/$connectorId/approve" -Token $token -Body @{
    executionId = $executionId
} | Out-Null

Write-Host "Waiting for deploy completion after approval"
$final = Wait-DeploymentCompletion -ConnectorId $connectorId -Token $token

Write-Host "Smoke OK: connector=$connectorId execution=$executionId status=$($final.status) stage=$($final.currentStage)"
