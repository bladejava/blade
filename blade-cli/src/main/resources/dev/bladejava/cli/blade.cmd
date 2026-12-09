@echo off
rem blade.cmd starts every Blade command for this project, such as blade run. Keep it in Git.
rem
rem The first time, it brings Blade @BLADE_VERSION@ and the Java that Blade runs on into %USERPROFILE%\.blade,
rem and checks both against the SHA-256 written here. It never looks for a Java on this computer and changes
rem nothing else: not PATH, not JAVA_HOME, not the Java that is there. No administrator rights are needed.
rem It uses curl.exe, tar.exe and certutil.exe, which Windows has since Windows 10 1803.
rem
rem   BLADE_DOWNLOAD  where Blade and its Java come from: an address, a directory or a file:/// address
rem   HTTPS_PROXY, NO_PROXY  as curl reads them
setlocal EnableExtensions DisableDelayedExpansion

set "BLADE_VERSION=@BLADE_VERSION@"
set "BLADE_SHA256=@BLADE_SHA256@"
set "JAVA_VERSION=27.0.1.1+4"
set "JAVA_FILE=OpenJDK27U-jdk_x64_windows_hotspot_27.0.1.1_4.zip"
set "JAVA_SHA256=e3e9ac4d0f9213ae8b79021063bcfe3111aabf42b94b9a28e836fe75e719fd87"

if defined USERPROFILE goto :home
echo USERPROFILE is not set, so Blade does not know where .blade is. Set it to your home directory. 1>&2
exit /b 1
:home
set "BLADE_HOME=%USERPROFILE%\.blade"

set "JAR=%BLADE_HOME%\blade\%BLADE_VERSION%\blade-cli.jar"
set "JAVA_DIR=%BLADE_HOME%\java\%JAVA_VERSION%"
if exist "%JAR%" goto :have_jar
set "FROM=%BLADE_DOWNLOAD%"
if not defined FROM set "FROM=https://github.com/bladejava/blade/releases/download/v%BLADE_VERSION%"
call :fetch blade-cli.jar %BLADE_SHA256% "%JAR%" || exit /b 1
:have_jar
if exist "%JAVA_DIR%\bin\java.exe" goto :have_java
call :install_java || exit /b 1
:have_java

rem An option left over from an older Java stops a new one before Blade can say a word.
set "JAVA_TOOL_OPTIONS="
set "_JAVA_OPTIONS="
set "JDK_JAVA_OPTIONS="
set "CLASSPATH="
set "JAVA_HOME=%JAVA_DIR%"
"%JAVA_DIR%\bin\java.exe" "-Duser.home=%USERPROFILE%" -jar "%JAR%" %*
exit /b %ERRORLEVEL%

rem Unpacked next to its place, then renamed: a run that is cut off leaves no half Java behind.
:install_java
if not exist "%BLADE_HOME%\java" mkdir "%BLADE_HOME%\java"
set "ARCHIVE=%BLADE_HOME%\java\%JAVA_FILE%"
if exist "%ARCHIVE%" goto :unpack
set "FROM=%BLADE_DOWNLOAD%"
if not defined FROM set "FROM=https://github.com/adoptium/temurin27-binaries/releases/download/jdk-27.0.1.1%%2B4"
call :fetch %JAVA_FILE% %JAVA_SHA256% "%ARCHIVE%" || exit /b 1
:unpack
set "UNPACK=%BLADE_HOME%\java\unpack-%RANDOM%%RANDOM%"
mkdir "%UNPACK%"
"%SystemRoot%\System32\tar.exe" -xf "%ARCHIVE%" -C "%UNPACK%"
if errorlevel 1 goto :unpack_failed
set "TOP="
for /d %%d in ("%UNPACK%\*") do set "TOP=%%d"
if not defined TOP goto :unpack_failed
if exist "%JAVA_DIR%\bin\java.exe" goto :unpacked
move "%TOP%" "%JAVA_DIR%" >nul
if errorlevel 1 goto :unpack_failed
:unpacked
rmdir /s /q "%UNPACK%"
del "%ARCHIVE%"
exit /b 0
:unpack_failed
rmdir /s /q "%UNPACK%" 2>nul
del "%ARCHIVE%" 2>nul
echo Could not unpack %ARCHIVE%. Run the command again. 1>&2
exit /b 1

rem fetch NAME SHA256 FILE: FILE is there whole and checked, or not at all. A download that was cut off goes
rem on where it stopped the next time.
:fetch
set "NAME=%~1"
set "WANT=%~2"
set "DEST=%~3"
set "PART=%~3.part"
if "%FROM:~-1%"=="/" set "FROM=%FROM:~0,-1%"
if "%FROM:~-1%"=="\" set "FROM=%FROM:~0,-1%"
set "URL=%FROM%/%NAME%"
for %%f in ("%DEST%") do if not exist "%%~dpf" mkdir "%%~dpf"
if /i "%FROM:~0,7%"=="http://" goto :fetch_http
if /i "%FROM:~0,8%"=="https://" goto :fetch_http
set "SOURCE=%FROM%"
if /i "%SOURCE:~0,8%"=="file:///" set "SOURCE=%SOURCE:~8%"
set "SOURCE=%SOURCE:/=\%"
copy /y "%SOURCE%\%NAME%" "%PART%" >nul 2>nul
if errorlevel 1 goto :fetch_missing
goto :fetch_check
:fetch_http
echo Downloading %URL%, once, into %DEST%
set "TRIES=0"
:fetch_again
rem Under 1 KB a second for 20 seconds counts as cut off.
"%SystemRoot%\System32\curl.exe" -fsSL --connect-timeout 20 --speed-limit 1000 --speed-time 20 -C - -o "%PART%" "%URL%"
if not errorlevel 1 goto :fetch_check
rem These say that the server cannot go on in the middle.
if %ERRORLEVEL%==22 del "%PART%" 2>nul
if %ERRORLEVEL%==33 del "%PART%" 2>nul
if %ERRORLEVEL%==36 del "%PART%" 2>nul
set /a TRIES+=1
if %TRIES% LSS 5 goto :fetch_again
goto :fetch_unreachable
:fetch_check
set "GOT="
for /f "skip=1 delims=" %%h in ('certutil -hashfile "%PART%" SHA256') do if not defined GOT set "GOT=%%h"
if not defined GOT set "GOT=none"
set "GOT=%GOT: =%"
if /i "%GOT%"=="%WANT%" goto :fetch_done
del "%PART%" 2>nul
echo What came from %URL% does not match its SHA-256. Nothing was installed. Run the command again; if it happens again, something on the way changes it. 1>&2
exit /b 1
:fetch_done
move /y "%PART%" "%DEST%" >nul
exit /b 0
:fetch_missing
echo There is no %SOURCE%\%NAME%. Set BLADE_DOWNLOAD to a directory that has %NAME%. 1>&2
exit /b 1
:fetch_unreachable
del "%PART%" 2>nul
echo Could not download %URL%. Behind a proxy, set HTTPS_PROXY, and NO_PROXY for the hosts to reach directly. Without a network, set BLADE_DOWNLOAD to a directory that has %NAME%. 1>&2
exit /b 1
