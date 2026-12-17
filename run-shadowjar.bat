@echo off
setlocal
set JAVA_HOME=C:\Users\Public\wpilib\2027_alpha7\jdk
set PATH=%JAVA_HOME%\bin;%PATH%
cd /d C:\Users\ryan\Projects\photon-napa
echo START %DATE% %TIME%> C:\Users\ryan\Projects\photon-napa\shadowjar-linuxarm64.log
call C:\Users\ryan\Projects\photon-napa\gradlew.bat shadowJar -PArchOverride=linuxarm64 --no-daemon >> C:\Users\ryan\Projects\photon-napa\shadowjar-linuxarm64.log 2>&1
echo EXIT %ERRORLEVEL% %DATE% %TIME%>> C:\Users\ryan\Projects\photon-napa\shadowjar-linuxarm64.log
endlocal
