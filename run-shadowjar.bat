@echo off
rem Build the PenguinPV server jar (UI included) with the WPILib JDK.
rem   run-shadowjar.bat                 -> jar for this machine (winx64 here)
rem   run-shadowjar.bat linuxarm64      -> jar for SystemCore / other arm64 Linux coprocessors
rem :photon-targeting:jar must come first, or photon-core packs no photontargeting JNI (NAPA).
rem Output: photon-server\build\libs\photonvision-<version>-<arch>.jar, log in shadowjar-<arch>.log
setlocal
set ARCH=%~1
if "%JAVA_HOME%"=="" set JAVA_HOME=C:\Users\Public\wpilib\2027_alpha7\jdk
set PATH=%JAVA_HOME%\bin;%PATH%
cd /d "%~dp0"
set ARCHARG=
set LOGNAME=native
if not "%ARCH%"=="" (
  set ARCHARG=-PArchOverride=%ARCH%
  set LOGNAME=%ARCH%
)
echo START %DATE% %TIME%> "shadowjar-%LOGNAME%.log"
call gradlew.bat :photon-server:buildAndCopyUI :photon-targeting:jar :photon-server:shadowJar %ARCHARG% --no-daemon >> "shadowjar-%LOGNAME%.log" 2>&1
echo EXIT %ERRORLEVEL% %DATE% %TIME%>> "shadowjar-%LOGNAME%.log"
endlocal
