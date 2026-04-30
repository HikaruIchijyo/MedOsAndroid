Dim fso, sh, script
Set fso = CreateObject("Scripting.FileSystemObject")
Set sh  = CreateObject("WScript.Shell")
script  = fso.BuildPath(fso.GetParentFolderName(WScript.ScriptFullName), "app\START_DEV.ps1")
sh.Run "powershell.exe -ExecutionPolicy Bypass -WindowStyle Hidden -File """ & script & """", 0, False
Set sh  = Nothing
Set fso = Nothing
