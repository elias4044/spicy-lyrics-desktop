# Build the Windows installer with a bundled runtime

Gradle downloads OpenJFX for the desktop interface and includes it in the application distribution. A separate JavaFX SDK installation is optional.

```powershell
$jbr = 'C:\Program Files\JetBrains\IntelliJ IDEA 2026.3\jbr'
.\scripts\package-windows.ps1 -Version 0.1.6 -WixBin .\desktop\build\local-check\wix314 -RuntimeImage $jbr -OutputDirectory .\desktop\build\package-local-0.1.6
```

The installer is `desktop\build\package-local-0.1.5\SpicyLyrics-0.1.5.msi`. Use a fresh output directory when rebuilding.
