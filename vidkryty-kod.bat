@echo off
chcp 65001 >nul
cd /d "%~dp0"
set "PATH=%ProgramFiles%\GitHub CLI;%PATH%"
gh auth status >nul 2>nul
if errorlevel 1 gh auth login --hostname github.com --git-protocol https --web --clipboard
for /f %%a in ('gh api user --jq .login') do set OWNER=%%a
set REPO=%OWNER%/NikaVideoTranslate
gh repo edit %REPO% --visibility public --accept-visibility-change-consequences > "%~dp0error.txt" 2>&1
if errorlevel 1 goto fail
del "%~dp0error.txt" >nul 2>nul
echo Код Ніки Переклад відео відкрито. Тепер його може взяти будь-хто.
echo Коли людина візьме код, закрийте його знову файлом zakryty-kod.bat.
powershell -c "[console]::beep(800,500)"
pause
exit /b
:fail
clip < "%~dp0error.txt"
echo Не вдалося відкрити код. Помилку скопійовано, вона у файлі error.txt.
powershell -c "[console]::beep(400,800)"
pause
