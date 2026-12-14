# AgentFlow 一键启动脚本
# 用法：
#   .\start.ps1            优先使用 .tools 下的便携 JDK 17 / Maven；如未打包则先打包，然后启动
#   .\start.ps1 -Build     强制重新打包后启动
# 启动前可按需设置环境变量（示例）：
#   $env:AGENTFLOW_LLM_PROVIDER = 'deepseek'
#   $env:AGENTFLOW_LLM_API_KEY  = 'sk-xxx'
#   $env:AGENTFLOW_PORT         = '8080'

param([switch]$Build)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $root

# 1. 定位 JDK 17（优先工作区内置 .tools，其次系统 JAVA_HOME / PATH）
$tools = Join-Path $root '.tools'
$jdk = $null
if (Test-Path $tools) {
    $jdk = Get-ChildItem $tools -Directory -Filter 'jdk-17*' -ErrorAction SilentlyContinue | Select-Object -First 1
}
if ($jdk) {
    $env:JAVA_HOME = $jdk.FullName
    $env:AGENTFLOW_JAVA_HOME = $jdk.FullName
    $env:PATH = (Join-Path $jdk.FullName 'bin') + ';' + $env:PATH
    $java = Join-Path $jdk.FullName 'bin\java.exe'
} elseif ($env:JAVA_HOME) {
    $java = Join-Path $env:JAVA_HOME 'bin\java.exe'
    if (-not $env:AGENTFLOW_JAVA_HOME) { $env:AGENTFLOW_JAVA_HOME = $env:JAVA_HOME }
} else {
    $java = 'java'
}

# 2. 定位 Maven（优先工作区内置 .tools\maven）
$mvn = Join-Path $tools 'maven\bin\mvn.cmd'
if (Test-Path $mvn) {
    $env:AGENTFLOW_MVN = $mvn
} else {
    $mvn = 'mvn'
}

# 3. 按需打包
$jar = Join-Path $root 'target\agentflow.jar'
if ($Build -or -not (Test-Path $jar)) {
    Write-Host '[AgentFlow] 正在打包（mvn -DskipTests package）...'
    & $mvn -B -q -DskipTests package
    if ($LASTEXITCODE -ne 0) { throw 'Maven 打包失败' }
}

# 4. 启动
$port = if ($env:AGENTFLOW_PORT) { $env:AGENTFLOW_PORT } else { '8080' }
Write-Host "[AgentFlow] 启动中，控制台地址：http://localhost:$port"
& $java -jar $jar
