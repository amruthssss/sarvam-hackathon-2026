#Requires -Version 7
# Fails if Android sources automate the phone beyond rule 6 as changed by the owner (A4).
# The one action allowed is AccessibilityNodeInfo.ACTION_SET_TEXT, from typing/TypeForMe.kt only,
# after the user taps "Type it for me" for that step. So:
#   - performAction appears only in app/src/main/kotlin/app/nativeguide/typing/TypeForMe.kt, and
#     every occurrence there is performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, ...);
#   - dispatchGesture and performGlobalAction appear nowhere, and neither do the API 33 input-method
#     routes that can type, press keys or send (getInputMethod / inputMethod / InputMethod,
#     performEditorAction, sendKeyEvent, commitText, flagInputMethodEditor) or the API 33 touch route
#     (TouchInteractionController / getTouchInteractionController / touchInteractionController,
#     performLongClickAndStartDrag);
#   - the accessibility service config keeps android:canPerformGestures="false" (read as an XML attribute).
# AutomationScanTest (JVM) enforces the same rule; its own source holds these words as test data,
# so that one file is exempt here.
param([string]$Root = (Join-Path $PSScriptRoot '..' 'android'))
$ErrorActionPreference = 'Stop'

if (-not (Test-Path $Root)) { Write-Host "no-automation-check: path not found: $Root"; exit 2 }
$Root = (Resolve-Path $Root).Path

$typingFile = 'app/src/main/kotlin/app/nativeguide/typing/TypeForMe.kt'
$scanTest = 'app/src/test/kotlin/app/nativeguide/typing/AutomationScanTest.kt'
$configFile = 'app/src/main/res/xml/accessibility_service_config.xml'

function Get-Rel([string]$Path) { [IO.Path]::GetRelativePath($Root, $Path).Replace('\', '/') }

# Generated output (build, .gradle, a module's IDE bin folder) is skipped, judged by the path relative to -Root only.
$files = @(Get-ChildItem -Path $Root -Recurse -File -Include *.kt, *.kts, *.java, *.xml |
    Where-Object {
        $rel = Get-Rel $_.FullName
        $rel -notmatch '(^|/)(build|\.gradle)/' -and $rel -notmatch '^[^/]+/bin/' -and $rel -ne $scanTest
    })

if ($files.Count -eq 0) { Write-Host "no-automation-check: no source files found under $Root"; exit 2 }

$problems = @()

$forbidden = '\b(dispatchGesture|performGlobalAction|getInputMethod|inputMethod|InputMethod|performEditorAction|sendKeyEvent|commitText|flagInputMethodEditor|TouchInteractionController|getTouchInteractionController|touchInteractionController|performLongClickAndStartDrag)\b'
foreach ($hit in @($files | Select-String -Pattern $forbidden -CaseSensitive)) {
    $problems += "$($hit.Path):$($hit.LineNumber): $($hit.Matches[0].Value) is never allowed"
}

$allowed = '\bperformAction\(\s*AccessibilityNodeInfo\.ACTION_SET_TEXT\s*,'
$typingCalls = 0
foreach ($file in $files) {
    $text = Get-Content -LiteralPath $file.FullName -Raw
    if ($null -eq $text) { continue }
    $actions = [regex]::Matches($text, '\bperformAction\b').Count
    if ($actions -eq 0) { continue }
    $rel = Get-Rel $file.FullName
    if ($rel -ne $typingFile) {
        $problems += "$($file.FullName): performAction outside $typingFile"
        continue
    }
    $typingCalls = [regex]::Matches($text, $allowed).Count
    if ($typingCalls -ne $actions) {
        $problems += "$($file.FullName): performAction with an action other than ACTION_SET_TEXT"
    }
}

$config = Join-Path $Root $configFile
$androidNs = 'http://schemas.android.com/apk/res/android'
if (-not (Test-Path $config)) {
    $problems += "${configFile}: not found"
} else {
    try {
        [xml]$doc = Get-Content -LiteralPath $config -Raw
        $element = $doc.DocumentElement
        if ($element.LocalName -ne 'accessibility-service' -or $element.GetAttribute('canPerformGestures', $androidNs) -ne 'false') {
            $problems += "${configFile}: android:canPerformGestures must be false on <accessibility-service>"
        }
    } catch {
        $problems += "${configFile}: not readable as XML"
    }
}

foreach ($problem in $problems) { Write-Host $problem }
if ($problems.Count -gt 0) {
    Write-Host "no-automation-check: FAILED ($($problems.Count) problem(s))"
    exit 1
}
Write-Host "no-automation-check: OK ($($files.Count) files; ACTION_SET_TEXT calls in TypeForMe.kt: $typingCalls)"
exit 0
