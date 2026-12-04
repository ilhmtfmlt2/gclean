@echo off
rem 用法: dl.bat "<url>" "<outfile>"
curl -L -m 900 --retry 3 -x http://127.0.0.1:7897 -o "%~2" "%~1" -w "http=%%{http_code} size=%%{size_download}\n"
