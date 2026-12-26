@echo off
chcp 65001 >nul
set LNG=en
for /f %%L in ('powershell -nologo -noprofile -command "(Get-UICulture).TwoLetterISOLanguageName"') do set LNG=%%L
if /i "%LNG%"=="uk" goto m_uk
if /i "%LNG%"=="ru" goto m_ru
goto m_en
:m_uk
set M_GITINST=Встановлюю Git. Зачекайте.
set M_GITDONE=Git встановлено. Закрийте це вікно і запустіть файл ще раз.
set M_GHINST=Встановлюю програму входу в GitHub. Зачекайте.
set M_RERUN=Закрийте це вікно і запустіть файл ще раз.
set M_LOGIN1=ВХІД В GITHUB. Зараз буде 3 дії:
set M_LOGIN2=1. Натисніть Enter тут.
set M_LOGIN3=2. У браузері натисніть Control V, потім Enter. Код вже скопійовано.
set M_LOGIN4=3. Якщо є кнопка Authorize, натисніть її.
set M_SCOPE=Потрібен додатковий дозвіл. Зробіть так само: Enter тут, у браузері Control V, Enter, Authorize.
set M_MYREPO=Мій репозиторій:
set M_NONET=Немає зв'язку з GitHub: комп'ютер не може дістати github.com. Перевірте інтернет (або вимкніть VPN чи проксі, якщо вони є) і запустіть цей файл ще раз.
set M_PUSHERR=ПОМИЛКА. Скопіюйте весь текст з вікна і надішліть Claude.
set M_WAIT=Файли завантажено. Тепер чекаю, поки GitHub збере Ніку Переклад відео. Перша збірка триває близько 10 хвилин, далі швидше. Не закривайте вікно.
set M_NORUNINFO=Збірка не з'явилася. Збираю відомості для Claude.
set M_NORUN1=ЗБІРКА НЕ ЗАПУСТИЛАСЯ. Відомості скопійовано.
set M_NORUN2=Напишіть Claude і натисніть Control V, щоб вставити їх.
set M_FAIL1=ЗБІРКА НЕ ВДАЛАСЯ. Текст помилки вже скопійовано.
set M_FAIL2=Напишіть Claude і натисніть Control V, щоб вставити його.
set M_REPO=Репозиторій:
set M_APKFILE=Файл для телефона:
set M_DONE=ГОТОВО. Програму Ніка Переклад відео скачано в папку apk поруч із цим файлом. Її назва NikaVideoTranslate і номер збірки. Відкриваю її.
set M_UPDOK=Оновлення опубліковано, телефони отримають його самі:
set M_UPDERR=Оновлення не опубліковано. Програма зібрана, але телефони її самі не отримають.
set M_NOTES=Збірка
goto m_done
:m_ru
set M_GITINST=Устанавливаю Git. Подождите.
set M_GITDONE=Git установлен. Закройте это окно и запустите файл ещё раз.
set M_GHINST=Устанавливаю программу входа в GitHub. Подождите.
set M_RERUN=Закройте это окно и запустите файл ещё раз.
set M_LOGIN1=ВХОД В GITHUB. Сейчас будет 3 действия:
set M_LOGIN2=1. Нажмите Enter здесь.
set M_LOGIN3=2. В браузере нажмите Control V, затем Enter. Код уже скопирован.
set M_LOGIN4=3. Если есть кнопка Authorize, нажмите её.
set M_SCOPE=Нужно дополнительное разрешение. Сделайте то же самое: Enter здесь, в браузере Control V, Enter, Authorize.
set M_MYREPO=Мой репозиторий:
set M_NONET=Нет связи с GitHub: компьютер не может достучаться до github.com. Проверьте интернет (или отключите VPN или прокси, если они есть) и запустите этот файл ещё раз.
set M_PUSHERR=ОШИБКА. Скопируйте весь текст из окна и отправьте Claude.
set M_WAIT=Файлы загружены. Теперь жду, пока GitHub соберёт Нику Перевод видео. Первая сборка около 10 минут. Не закрывайте окно.
set M_NORUNINFO=Сборка не появилась. Собираю сведения для Claude.
set M_NORUN1=СБОРКА НЕ ЗАПУСТИЛАСЬ. Сведения скопированы.
set M_NORUN2=Напишите Claude и нажмите Control V, чтобы вставить их.
set M_FAIL1=СБОРКА НЕ УДАЛАСЬ. Текст ошибки уже скопирован.
set M_FAIL2=Напишите Claude и нажмите Control V, чтобы вставить его.
set M_REPO=Репозиторий:
set M_APKFILE=Файл для телефона:
set M_DONE=ГОТОВО. Программа Ника Перевод видео скачана в папку apk рядом с этим файлом. Её имя NikaVideoTranslate и номер сборки. Открываю её.
set M_UPDOK=Обновление опубликовано, телефоны получат его сами:
set M_UPDERR=Обновление не опубликовано. Программа собрана, но телефоны её сами не получат.
set M_NOTES=Сборка
goto m_done
:m_en
set M_GITINST=Installing Git. Please wait.
set M_GITDONE=Git is installed. Close this window and run this file again.
set M_GHINST=Installing the GitHub sign-in tool. Please wait.
set M_RERUN=Close this window and run this file again.
set M_LOGIN1=GITHUB SIGN-IN. There are 3 steps:
set M_LOGIN2=1. Press Enter here.
set M_LOGIN3=2. In the browser press Control V, then Enter. The code is already copied.
set M_LOGIN4=3. If there is an Authorize button, press it.
set M_SCOPE=An extra permission is needed. Do the same: Enter here, in the browser Control V, Enter, Authorize.
set M_MYREPO=My repository:
set M_NONET=No connection to GitHub: the computer cannot reach github.com. Check the internet (or turn off a VPN or proxy) and run this file again.
set M_PUSHERR=ERROR. Copy all the text from this window and send it to Claude.
set M_WAIT=The files are uploaded. Now waiting for GitHub to build Nika Video Translate. The first build takes about 10 minutes. Do not close this window.
set M_NORUNINFO=The build did not appear. Collecting details for Claude.
set M_NORUN1=THE BUILD DID NOT START. The details are copied.
set M_NORUN2=Write to Claude and press Control V to paste them.
set M_FAIL1=THE BUILD FAILED. The error text is already copied.
set M_FAIL2=Write to Claude and press Control V to paste it.
set M_REPO=Repository:
set M_APKFILE=File for the phone:
set M_DONE=DONE. The Nika Video Translate app was downloaded to the apk folder next to this file. Its name is NikaVideoTranslate plus the build number. Opening it.
set M_UPDOK=The update is published, the phones will get it by themselves:
set M_UPDERR=The update was not published. The app is built, but the phones will not get it by themselves.
set M_NOTES=Build
goto m_done
:m_done
cd /d "%~dp0"
set GH=%ProgramFiles%\GitHub CLI\gh.exe
set "PATH=%ProgramFiles%\GitHub CLI;%PATH%"

where git >nul 2>nul
if errorlevel 1 (
  echo %M_GITINST%
  winget install --id Git.Git -e --accept-package-agreements --accept-source-agreements
  echo %M_GITDONE%
  pause
  exit /b
)

if not exist "%GH%" (
  echo %M_GHINST%
  winget install --id GitHub.cli -e --accept-package-agreements --accept-source-agreements
)
if not exist "%GH%" (
  echo %M_RERUN%
  pause
  exit /b
)

gh auth status >nul 2>nul
if errorlevel 1 (
  echo.
  echo %M_LOGIN1%
  echo %M_LOGIN2%
  echo %M_LOGIN3%
  echo %M_LOGIN4%
  echo.
  gh auth login --hostname github.com --git-protocol https --web --clipboard
)
gh auth status 2>&1 | find "workflow" >nul
if errorlevel 1 (
  echo.
  echo %M_SCOPE%
  gh auth refresh -h github.com -s workflow --clipboard
)
gh auth setup-git

for /f "delims=" %%a in ('git config --global user.name 2^>nul') do set GN=%%a
if not defined GN git config --global user.name "Volodymyr Shubynets"
for /f "delims=" %%a in ('git config --global user.email 2^>nul') do set GE=%%a
if not defined GE git config --global user.email "volodymyrsh0412@gmail.com"

rem Without internet "gh api user" gives nothing and the address becomes github.com//NikaVideoTranslate: check, retry, explain.
set OWNER=
set TRY=0
:owner
set /a TRY+=1
for /f %%a in ('gh api user --jq .login 2^>nul') do set OWNER=%%a
if defined OWNER goto owner_ok
if %TRY% GEQ 4 goto nonet
echo ... %TRY% ...
timeout /t 5 /nobreak >nul
goto owner
:nonet
echo.
echo %M_NONET%
echo %M_NONET%> "%~dp0error.txt"
powershell -c "[console]::beep(400,700)"
pause
exit /b
:owner_ok
set REPO=%OWNER%/NikaVideoTranslate
set URL=https://github.com/%REPO%.git
set LOG=%~dp0nika-vidtrans-log.txt
echo %M_MYREPO% https://github.com/%REPO%
rem Nika Video Translate: the code repository is public (it can be closed with zakryty-kod.bat); the builds for phones go to NikaVideoTranslate-updates.
gh repo create %REPO% --public --description "Nika Video Translate - live voice translation of videos for blind users (test)" >nul 2>nul
if not exist .git git init
git rm --cached -q error.txt >nul 2>nul
git rm --cached -q nika-vidtrans-log.txt >nul 2>nul
git rm -r --cached -q apk >nul 2>nul
git rm -r --cached -q logs >nul 2>nul
git add -A
git commit --allow-empty -m "Nika Video Translate"
git branch -M main
git remote remove origin >nul 2>nul
git remote add origin %URL%
git push -u origin main --force > "%LOG%" 2>&1
if errorlevel 1 (
  type "%LOG%"
  copy /y "%LOG%" "%~dp0error.txt" >nul
  clip < "%~dp0error.txt"
  echo.
  echo %M_PUSHERR%
  echo %M_FAIL2%
  pause
  exit /b
)
echo.
echo %M_WAIT%
for /f %%s in ('git rev-parse HEAD') do set SHA=%%s
set RID=
set N=0
:waitrun
for /f %%i in ('gh run list --repo %REPO% --commit %SHA% --limit 1 --json databaseId --jq ".[0].databaseId" 2^>nul') do set RID=%%i
if defined RID goto gotrun
set /a N+=1
if %N% GEQ 30 goto norun
timeout /t 5 /nobreak >nul
goto waitrun
:norun
echo %M_NORUNINFO%> "%~dp0error.txt"
gh workflow list --repo %REPO% >> "%~dp0error.txt" 2>&1
gh run list --repo %REPO% >> "%~dp0error.txt" 2>&1
git ls-files .github >> "%~dp0error.txt" 2>&1
git log --oneline -3 >> "%~dp0error.txt" 2>&1
clip < "%~dp0error.txt"
powershell -c "[console]::beep(400,800)"
echo.
echo %M_NORUN1%
echo %M_NORUN2%
pause
exit /b
:gotrun
gh run watch %RID% --repo %REPO% >nul 2>nul
set ST=
for /f %%s in ('gh run view %RID% --repo %REPO% --json status --jq .status 2^>nul') do set ST=%%s
if not "%ST%"=="completed" (
  timeout /t 30 /nobreak >nul
  goto gotrun
)
set CONC=
for /f %%c in ('gh run view %RID% --repo %REPO% --json conclusion --jq .conclusion 2^>nul') do set CONC=%%c
if not "%CONC%"=="success" (
  gh run view %RID% --repo %REPO% --log-failed > "%~dp0error.txt" 2>&1
  clip < "%~dp0error.txt"
  powershell -c "[console]::beep(400,800)"
  echo.
  echo %M_FAIL1%
  echo %M_FAIL2%
  pause
  exit /b
)
if exist "%~dp0apk" rmdir /s /q "%~dp0apk"
gh run download %RID% --repo %REPO% -n NikaVideoTranslate-apk -D "%~dp0apk"
echo Build %RID% >> "%LOG%"
if exist "%~dp0logs" rmdir /s /q "%~dp0logs"
gh run download %RID% --repo %REPO% -p "log-*" -D "%~dp0logs" >> "%LOG%" 2>&1
gh run view %RID% --repo %REPO% >> "%LOG%" 2>&1
set APKF=
for %%f in ("%~dp0apk\*.apk") do (
  set "APKF=%%f"
  set "APKN=%%~nf"
)
rem The builds go also to the open repository of the updates, so the code repository can be closed.
set UPD=%OWNER%/NikaVideoTranslate-updates
gh repo view %UPD% >nul 2>nul
if errorlevel 1 gh repo create %UPD% --public --add-readme --description "Nika Video Translate updates - APK files" >nul 2>nul
set UPDOK=0
if defined APKF (
  call set "BN=%%APKN:NikaVideoTranslate-=%%"
  call gh release create v%%BN%% "%%APKF%%" --repo %REPO% --title "%%BN%%" --notes-file "%~dp0android\app\src\main\assets\whatsnew.txt" --latest >> "%LOG%" 2>&1
  call gh release create v%%BN%% "%%APKF%%" --repo %UPD% --title "%%BN%%" --notes-file "%~dp0android\app\src\main\assets\whatsnew.txt" --latest >> "%LOG%" 2>&1 && set UPDOK=1
)
if "%UPDOK%"=="1" (echo %M_UPDOK% https://github.com/%UPD%/releases) else (echo %M_UPDERR%)
if "%UPDOK%"=="0" (
  copy /y "%LOG%" "%~dp0error.txt" >nul
  clip < "%~dp0error.txt"
)
powershell -c "[console]::beep(800,500)"
echo.
echo %M_REPO% https://github.com/%REPO%
for %%f in ("%~dp0apk\*.apk") do echo %M_APKFILE% %%~nxf
echo %M_DONE%
explorer "%~dp0apk"
pause
