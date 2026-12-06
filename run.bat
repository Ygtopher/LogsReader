@echo off
setlocal
cd /d "%~dp0"
if not exist "target\classes" (
    call mvn compile
)
set "FX=%USERPROFILE%\.m2\repository\org\openjfx"
set "MP=%FX%\javafx-base\21.0.5\javafx-base-21.0.5-win.jar;%FX%\javafx-base\21.0.5\javafx-base-21.0.5.jar;%FX%\javafx-controls\21.0.5\javafx-controls-21.0.5-win.jar;%FX%\javafx-controls\21.0.5\javafx-controls-21.0.5.jar;%FX%\javafx-fxml\21.0.5\javafx-fxml-21.0.5-win.jar;%FX%\javafx-fxml\21.0.5\javafx-fxml-21.0.5.jar;%FX%\javafx-graphics\21.0.5\javafx-graphics-21.0.5-win.jar;%FX%\javafx-graphics\21.0.5\javafx-graphics-21.0.5.jar"
set "CP=%~dp0target\classes;%USERPROFILE%\.m2\repository\com\github\mwiede\jsch\0.2.21\jsch-0.2.21.jar;%USERPROFILE%\.m2\repository\com\google\code\gson\gson\2.11.0\gson-2.11.0.jar;%USERPROFILE%\.m2\repository\com\google\errorprone\error_prone_annotations\2.27.0\error_prone_annotations-2.27.0.jar"
start "" javaw --module-path "%MP%" --add-modules javafx.base,javafx.controls,javafx.fxml,javafx.graphics -cp "%CP%" com.logsreader.Launcher
