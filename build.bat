@echo off
cd /d "%~dp0"
if not exist gradle-9.2.1 (
  echo Downloading Gradle, please wait...
  curl -L -o gradle.zip https://services.gradle.org/distributions/gradle-9.2.1-bin.zip
  tar -xf gradle.zip
  del gradle.zip
)
call gradle-9.2.1\bin\gradle.bat build
if errorlevel 1 (echo BUILD FAILED - copy the red text and send it to Claude) else (echo DONE - your plugin is in build\libs)
pause
