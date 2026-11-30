; repkg-gui NSIS 安装钩子
; 用于 Tauri v2 NSIS 打包器的自定义钩子脚本
; 通过 tauri.conf.json 的 installerHooks 配置引用

Var DeleteRecoveryRecords
LangString un.RepkgRecoveryRecords 2052 "仍有提取恢复记录。是否删除这些记录？$\r$\n$\r$\n是：删除记录。否：保留记录并继续卸载。$\r$\n取消：停止卸载，可先复制以下目录。$\r$\n$LOCALAPPDATA\repkg-gui\publish-journals"
LangString un.RepkgRecoveryRecords 1028 "仍有提取復原記錄。是否刪除這些記錄？$\r$\n$\r$\n是：刪除記錄。否：保留記錄並繼續解除安裝。$\r$\n取消：停止解除安裝，可先複製下列資料夾。$\r$\n$LOCALAPPDATA\repkg-gui\publish-journals"
LangString un.RepkgRecoveryRecords 1033 "Extraction recovery records remain. Delete them?$\r$\n$\r$\nYes: delete the records. No: keep them and continue uninstalling.$\r$\nCancel: stop uninstalling so you can copy this folder first.$\r$\n$LOCALAPPDATA\repkg-gui\publish-journals"
LangString un.RepkgRecoveryRecords 1041 "抽出の復元記録が残っています。削除しますか？$\r$\n$\r$\nはい：記録を削除します。いいえ：記録を保持してアンインストールを続けます。$\r$\nキャンセル：アンインストールを中止し、次のフォルダーを先にコピーできます。$\r$\n$LOCALAPPDATA\repkg-gui\publish-journals"

!macro REPKG_CLOSE_RUNNING_APP
    ${Do}
        nsExec::ExecToStack 'cmd /C tasklist /FI "IMAGENAME eq repkg-gui.exe" /NH | find /I "repkg-gui.exe"'
        Pop $0
        Pop $1
        ${If} $0 <> 0
            ${ExitDo}
        ${EndIf}

        ; 请求应用程序正常关闭，避免中断正在写入的设置或项目发布事务
        nsExec::ExecToLog 'taskkill /IM "repkg-gui.exe"'
        Pop $0

        StrCpy $2 0
        ${DoWhile} $2 < 20
            Sleep 500
            nsExec::ExecToStack 'cmd /C tasklist /FI "IMAGENAME eq repkg-gui.exe" /NH | find /I "repkg-gui.exe"'
            Pop $0
            Pop $1
            ${If} $0 <> 0
                ${Break}
            ${EndIf}
            IntOp $2 $2 + 1
        ${Loop}

        ${If} $0 <> 0
            ${ExitDo}
        ${EndIf}

        IfSilent 0 +2
            Abort

        MessageBox MB_RETRYCANCEL|MB_ICONEXCLAMATION \
            "RePKG-GUI is still running and may be finishing a write operation. Please close it and click Retry, or Cancel to abort." \
            IDRETRY +2
            Abort
    ${Loop}
!macroend

; ============================================================
; 安装前钩子 - 在复制文件之前执行
; ============================================================
!macro NSIS_HOOK_PREINSTALL
    ; 正常关闭运行中的应用程序，等待其完成写入并退出
    !insertmacro REPKG_CLOSE_RUNNING_APP

    ; 由 Tauri 的安装清单覆盖应用文件，保留 bin 内的其他文件。
    SetOverwrite on
!macroend

; ============================================================
; 安装后钩子 - 在所有文件复制完成后执行
; ============================================================
!macro NSIS_HOOK_POSTINSTALL
    ; 写入额外的注册表信息（安装大小估算）
    ${GetSize} "$INSTDIR" "/S=0K" $0 $1 $2
    IntFmt $0 "0x%08X" $0
    WriteRegDWORD SHCTX "Software\Microsoft\Windows\CurrentVersion\Uninstall\${PRODUCTNAME}" \
                  "EstimatedSize" "$0"
!macroend

; ============================================================
; 卸载前钩子 - 在删除文件之前执行
; ============================================================
!macro NSIS_HOOK_PREUNINSTALL
    ; 正常关闭运行中的应用程序，等待其完成写入并退出
    !insertmacro REPKG_CLOSE_RUNNING_APP
    StrCpy $DeleteRecoveryRecords 0
    ${If} $DeleteAppDataCheckboxState = 1
    ${AndIf} $UpdateMode <> 1
    ${AndIf} $PassiveMode <> 1
    ${AndIfNot} ${Silent}
        StrCpy $DeleteRecoveryRecords 1
        StrCpy $R0 "$LOCALAPPDATA\repkg-gui\publish-journals"
        StrCpy $R3 0
        FindFirst $R1 $R2 "$R0\*"
        ${DoWhile} $R2 != ""
            ${If} $R2 != "."
            ${AndIf} $R2 != ".."
            ${AndIf} ${FileExists} "$R0\$R2\*.jsonl"
                StrCpy $R3 1
                ${Break}
            ${EndIf}
            ClearErrors
            FindNext $R1 $R2
            ${If} ${Errors}
                ${Break}
            ${EndIf}
        ${Loop}
        ${If} $R1 != ""
            FindClose $R1
        ${EndIf}
        ${If} $R3 = 1
            MessageBox MB_YESNOCANCEL|MB_DEFBUTTON2 "$(un.RepkgRecoveryRecords)" /SD IDNO IDYES repkg_recovery_confirmed IDNO repkg_keep_recovery
            Abort
            repkg_keep_recovery:
                StrCpy $DeleteRecoveryRecords 0
            repkg_recovery_confirmed:
        ${EndIf}
    ${EndIf}
!macroend

; ============================================================
; 卸载后钩子 - 在删除文件之后执行
; ============================================================
!macro NSIS_HOOK_POSTUNINSTALL
    ; 沿用 Tauri 卸载页的删除数据选项。静默卸载和升级保留用户数据。
    ${If} $DeleteAppDataCheckboxState = 1
    ${AndIf} $UpdateMode <> 1
        RMDir /r "$APPDATA\repkg-gui"
        ${If} $DeleteRecoveryRecords = 1
            RMDir /r "$LOCALAPPDATA\repkg-gui\publish-journals"
            RMDir "$LOCALAPPDATA\repkg-gui"
        ${EndIf}
        Delete "$INSTDIR\settings.json"
        Delete "$INSTDIR\settings.json.bak"
        Delete "$INSTDIR\settings.json.*.bak"
        Delete "$INSTDIR\settings.json.lock"
        RMDir "$INSTDIR"
    ${EndIf}
!macroend
