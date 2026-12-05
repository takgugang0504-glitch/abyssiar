@echo off
setlocal
where gradle >nul 2>nul
if errorlevel 1 (
  echo Gradle was not found. Open this folder in IntelliJ IDEA or install Gradle 8+ and try again.
  exit /b 1
)
gradle build
if errorlevel 1 exit /b 1
echo.
echo Build finished. Look in build\libs\ for the mod JAR.
endlocal
