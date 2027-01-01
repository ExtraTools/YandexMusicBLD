Target amd64-unicode
Unicode true
RequestExecutionLevel user
ManifestDPIAware true
SetCompressor /SOLID lzma
!include "MUI2.nsh"
!include "LogicLib.nsh"
!include "WinVer.nsh"
!include "${WORK}\files.nsh"
!define PRODUCT "Яндекс Музыка BLD"
!define EXE "YandexMusicBLD.exe"
!define KEY "Software\Microsoft\Windows\CurrentVersion\Uninstall\ExtraTools.YandexMusicBLD"
Name "${PRODUCT}"
OutFile "${PACKAGE}"
InstallDir "$LOCALAPPDATA\Programs\YandexMusicBLD"
ShowInstDetails nevershow
ShowUninstDetails nevershow
VIProductVersion "${VERSION}.0"
VIAddVersionKey /LANG=1049 "ProductName" "YandexMusicBLD"
VIAddVersionKey /LANG=1049 "FileDescription" "Установка ${PRODUCT}"
VIAddVersionKey /LANG=1049 "FileVersion" "${VERSION}"
VIAddVersionKey /LANG=1049 "ProductVersion" "${VERSION}"
VIAddVersionKey /LANG=1049 "LegalCopyright" "YandexMusicBLD"
!define MUI_ICON "${ICON}"
!define MUI_UNICON "${ICON}"
!define MUI_WELCOMEFINISHPAGE_BITMAP "${WORK}\sun.bmp"
!define MUI_UNWELCOMEFINISHPAGE_BITMAP "${WORK}\sun.bmp"
!define MUI_WELCOMEPAGE_TITLE "Яндекс Музыка BLD"
!define MUI_WELCOMEPAGE_TEXT "Версия ${VERSION}   ·   Сборка ${BUILD}$\r$\n$\r$\nПриложение установится для текущего пользователя. Ярлык появится в меню «Пуск».$\r$\n$\r$\nЕсли BLD уже установлена, программа обновится. Ваша музыка и настройки сохранятся."
!define MUI_WELCOMEPAGE_TITLE_3LINES
!define MUI_BGCOLOR "121214"
!define MUI_TEXTCOLOR "FFFFFF"
!insertmacro MUI_PAGE_WELCOME
!insertmacro MUI_PAGE_INSTFILES
!define MUI_FINISHPAGE_TITLE "Музыка BLD установлена"
!define MUI_FINISHPAGE_TEXT "Приложение можно открыть из меню «Пуск»."
!define MUI_FINISHPAGE_RUN "$INSTDIR\${EXE}"
!insertmacro MUI_PAGE_FINISH
!define MUI_UNCONFIRMPAGE_TEXT_TOP "Приложение и ярлык будут удалены. Скачанная музыка и настройки останутся на компьютере."
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_LANGUAGE "Russian"

!macro Lock
    SetShellVarContext current
    SetRegView 64
    System::Call 'kernel32::CreateMutexW(p0,i0,w "Local\ExtraTools.YandexMusicBLD")p.r0 ?e'
    Pop $1
    ${If} $0 == 0
    ${OrIf} $1 == 183
        MessageBox MB_OK|MB_ICONEXCLAMATION "Закройте BLD через меню в трее и повторите попытку." /SD IDOK
        SetErrorLevel 2
        Abort
    ${EndIf}
    StrCpy $9 $0
!macroend

!macro CheckConflict FILE
    IfFileExists "$INSTDIR\${FILE}" conflict
!macroend

Function .onInit
    ${IfNot} ${AtLeastWin10}
        MessageBox MB_OK|MB_ICONSTOP "Нужна Windows 10 или новее." /SD IDOK
        SetErrorLevel 3
        Abort
    ${EndIf}
    !insertmacro Lock
    StrCpy $INSTDIR "$LOCALAPPDATA\Programs\YandexMusicBLD"
    ReadRegStr $0 HKCU "${KEY}" "InstallLocation"
    ${If} $0 != $INSTDIR
        !insertmacro EachFile CheckConflict
        !insertmacro CheckConflict "Uninstall.exe"
    ${EndIf}
    Return
    conflict:
    MessageBox MB_OK|MB_ICONSTOP "В каталоге $INSTDIR уже есть другие файлы приложения. Переместите их и повторите попытку." /SD IDOK
    SetErrorLevel 4
    Abort
FunctionEnd

Function un.onInit
    !insertmacro Lock
    ReadRegStr $0 HKCU "${KEY}" "InstallLocation"
    ${If} $0 != $INSTDIR
        SetErrorLevel 4
        Abort
    ${EndIf}
FunctionEnd

!macro Prepare DIR
    CreateDirectory "$INSTDIR\${DIR}"
    CreateDirectory "$2\old\${DIR}"
    CreateDirectory "$2\new\${DIR}"
!macroend

!macro Commit FILE
    ${If} ${FileExists} "$INSTDIR\${FILE}"
        Rename "$INSTDIR\${FILE}" "$2\old\${FILE}"
        IfErrors rollback
    ${EndIf}
    Rename "$2\new\${FILE}" "$INSTDIR\${FILE}"
    IfErrors rollback
!macroend

!macro Restore FILE
    ${IfNot} ${FileExists} "$2\new\${FILE}"
        Rename "$INSTDIR\${FILE}" "$2\new\${FILE}"
    ${EndIf}
    ${If} ${FileExists} "$2\old\${FILE}"
        Rename "$2\old\${FILE}" "$INSTDIR\${FILE}"
    ${EndIf}
!macroend

!macro DeleteFile FILE
    Delete "$INSTDIR\${FILE}"
!macroend
!macro RemoveDirectory DIR
    RMDir "$INSTDIR\${DIR}"
!macroend

Section "${PRODUCT}"
    ClearErrors
    SetOutPath "$INSTDIR"
    IfErrors failed
    GetTempFileName $2 "$INSTDIR"
    IfErrors failed
    StrCmp $2 "" failed
    Delete "$2"
    IfErrors failed
    System::Call 'kernel32::CreateDirectoryW(w r2,p0)i.r0'
    StrCmp $0 0 failed
    CreateDirectory "$2\old"
    CreateDirectory "$2\new"
    !insertmacro EachDir Prepare
    IfErrors cleanup
    !insertmacro Extract
    WriteUninstaller "$2\new\Uninstall.exe"
    SetOutPath "$INSTDIR"
    IfErrors cleanup
    !insertmacro EachFile Commit
    !insertmacro Commit "Uninstall.exe"
    RMDir /r "$2"
    CreateShortCut "$SMPROGRAMS\${PRODUCT}.lnk" "$INSTDIR\${EXE}"
    WriteRegStr HKCU "${KEY}" "DisplayName" "${PRODUCT}"
    WriteRegStr HKCU "${KEY}" "DisplayVersion" "${VERSION}"
    WriteRegStr HKCU "${KEY}" "Publisher" "ExtraTools"
    WriteRegStr HKCU "${KEY}" "URLInfoAbout" "https://github.com/ExtraTools/YandexMusicBLD"
    WriteRegStr HKCU "${KEY}" "DisplayIcon" "$INSTDIR\${EXE}"
    WriteRegStr HKCU "${KEY}" "InstallLocation" "$INSTDIR"
    WriteRegStr HKCU "${KEY}" "UninstallString" '$\"$INSTDIR\Uninstall.exe$\"'
    WriteRegStr HKCU "${KEY}" "QuietUninstallString" '$\"$INSTDIR\Uninstall.exe$\" /S'
    WriteRegDWORD HKCU "${KEY}" "NoModify" 1
    WriteRegDWORD HKCU "${KEY}" "NoRepair" 1
    WriteRegDWORD HKCU "${KEY}" "EstimatedSize" ${SIZE_KB}
    System::Call 'kernel32::CloseHandle(p r9)'
    Goto done
    rollback:
    !insertmacro EachFile Restore
    !insertmacro Restore "Uninstall.exe"
    GoTo failed
    cleanup:
    SetOutPath "$INSTDIR"
    RMDir /r "$2"
    failed:
    SetErrorLevel 5
    Abort "Не удалось записать файлы. Проверьте доступ к папке и свободное место."
    done:
SectionEnd

Section "Uninstall"
    SetOutPath "$TEMP"
    Delete "$INSTDIR\${EXE}"
    ${If} ${FileExists} "$INSTDIR\${EXE}"
        SetErrorLevel 5
        Abort "Не удалось удалить программу. Закройте её и повторите попытку."
    ${EndIf}
    !insertmacro EachFile DeleteFile
    !insertmacro ReverseDir RemoveDirectory
    Delete "$SMPROGRAMS\${PRODUCT}.lnk"
    DeleteRegKey HKCU "${KEY}"
    Delete "$INSTDIR\Uninstall.exe"
    RMDir "$INSTDIR"
SectionEnd
