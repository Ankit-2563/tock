@echo off
setlocal
cd /d "%~dp0"

python -m pip install --upgrade pip
python -m pip install -r requirements.txt
python -m PyInstaller --clean --noconfirm TockBridge-windows.spec
copy /Y "dist\TockBridge.exe" "%USERPROFILE%\Downloads\TockBridge.exe"

echo.
echo Built and copied to: "%USERPROFILE%\Downloads\TockBridge.exe"
pause
