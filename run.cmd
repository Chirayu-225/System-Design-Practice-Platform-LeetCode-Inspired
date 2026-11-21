@echo off
rem Starts the Python grader in its own window, then the Spring app in this one.
rem Usage: run.cmd   (from this folder, in Command Prompt)
setlocal
set "ROOT=%~dp0"
cd /d "%ROOT%"

rem First run: create .env from the template, with a random shared token.
if not exist ".env" (
    copy ".env.example" ".env" >nul
    for /f "delims=" %%t in ('python -c "import secrets; print(secrets.token_urlsafe(32))"') do (echo GRADER_TOKEN=%%t)>>".env"
    echo.
    echo Created .env with a random GRADER_TOKEN.
    echo Open .env, paste your GEMINI_API_KEY and GROQ_API_KEY, then run run.cmd again.
    exit /b 1
)

rem Grader port: GRADER_PORT from .env, default 8001. Spring reads the same value from .env.
set "GRADER_PORT=8001"
for /f "tokens=1,* delims==" %%a in ('findstr /b /c:"GRADER_PORT=" ".env"') do set "GRADER_PORT=%%b"

rem Fail fast with a clear message instead of a confusing crash if a port is already in use.
call :require_free_port %GRADER_PORT% "the grader - set a free GRADER_PORT in .env" || exit /b 1
call :require_free_port 8080 "the ScaleIT app" || exit /b 1

rem Grader virtual environment (pip is quick when everything is already installed).
if not exist "grader\.venv\Scripts\python.exe" (
    echo Creating grader virtual environment...
    python -m venv "grader\.venv" || exit /b 1
)
"grader\.venv\Scripts\python.exe" -m pip install --quiet --disable-pip-version-check -r "grader\requirements.txt" || exit /b 1

echo Starting grader on http://127.0.0.1:%GRADER_PORT% ...
start "ScaleIT grader" /D "%ROOT%grader" "%ROOT%grader\.venv\Scripts\python.exe" -m uvicorn app.main:app --host 127.0.0.1 --port %GRADER_PORT%

echo Starting ScaleIT on http://127.0.0.1:8080 ...
cd /d "%ROOT%app"
rem Classes from the old in-memory queue would still be on the classpath: clean them out once.
if exist "target\classes\dev\scaleit\grading\GradingWorker.class" call mvn -q clean
call mvn -q spring-boot:run -Dspring-boot.run.profiles=dev

rem App stopped: stop the grader window too. (If you answered Y to "Terminate batch job", close it yourself.)
taskkill /FI "WINDOWTITLE eq ScaleIT grader*" /T /F >nul 2>&1
endlocal
exit /b 0

:require_free_port
rem %1 = port, %2 = who needs it. findstr succeeds only if something is LISTENING on that port.
netstat -ano | findstr /r /c:"127.0.0.1:%~1 .*LISTENING" /c:"0.0.0.0:%~1 .*LISTENING" /c:"\[::\]:%~1 .*LISTENING" >nul
if errorlevel 1 exit /b 0
echo.
echo Port %~1 is already in use, so %~2 cannot start.
echo See what owns it:  netstat -ano ^| findstr :%~1
exit /b 1
