@echo off
setlocal
cd /d "%~dp0"

echo.
echo Building AUTO-DOK EXE...
echo.

call mvnw.cmd -Pexe -DskipTests package
if errorlevel 1 (
    echo.
    echo Build failed.
    exit /b 1
)

echo.
echo Done.
echo EXE folder: "%cd%\target\dist\AUTO-DOK"
echo Double-click: AUTO-DOK.exe
echo.
explorer "%cd%\target\dist\AUTO-DOK"
endlocal
