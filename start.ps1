# AgentFlow 一键启动脚本（Windows PowerShell 5.1 与 PowerShell 7 均可运行）
# 注意：本文件必须保持 UTF-8 带 BOM 编码 + CRLF 换行，否则 PowerShell 5.1 会把中文注释按 GBK 误读
# 用法：
#   .\start.ps1            优先使用 .tools 下的便携 JDK 17 / Maven；如未打包则先打包，然后启动
#   .\start.ps1 -Build     强制重新打包后启动
# 启动前可按需设置环境变量（示例）：
#   $env:AGENTFLOW_LLM_PROVIDER = 'deepseek'
#   $env:AGENTFLOW_LLM_API_KEY  = 'sk-xxx'
#   $env:AGENTFLOW_PORT         = '8080'

param([switch]$Build)

$ErrorActionPreference = 'Stop'

# 0. 定位脚本所在目录（$PSScriptRoot 在 PowerShell 3+ 都可用，各种调用方式下最稳）
$root = $PSScriptRoot
if (-not $root) {
    if ($MyInvocation.MyCommand.Path) { $root = Split-Path -Parent $MyInvocation.MyCommand.Path }
    elseif (Test-Path -LiteralPath (Join-Path (Get-Location).Path 'pom.xml')) { $root = (Get-Location).Path }
}
if (-not $root) {
    throw '无法定位脚本所在目录，请先 cd 到项目根目录（含 pom.xml 的目录）再执行 .\start.ps1'
}
Set-Location -LiteralPath $root

# 1. 定位 JDK 17（优先工作区内置 .tools，其次系统 JAVA_HOME / PATH）
$tools = Join-Path $root '.tools'
$jdk = $null
if (Test-Path -LiteralPath $tools) {
    $jdk = Get-ChildItem -LiteralPath $tools -Directory -Filter 'jdk-17*' -ErrorAction SilentlyContinue | Select-Object -First 1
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
if (Test-Path -LiteralPath $mvn) {
    $env:AGENTFLOW_MVN = $mvn
} else {
    $mvn = 'mvn'
}

# 3. 按需打包
$jar = Join-Path $root 'target\agentflow.jar'
if ($Build -or -not (Test-Path -LiteralPath $jar)) {
    Write-Host '[AgentFlow] 正在打包（mvn -DskipTests package）...'
    & $mvn -B -q -DskipTests package
    if ($LASTEXITCODE -ne 0) { throw 'Maven 打包失败' }
}

# 4. 启动
$port = if ($env:AGENTFLOW_PORT) { $env:AGENTFLOW_PORT } else { '8080' }
Write-Host "[AgentFlow] 启动中，控制台地址：http://localhost:$port"
& $java -jar $jar
