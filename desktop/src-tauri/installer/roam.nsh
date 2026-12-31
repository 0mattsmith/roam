; The installer in Roam's colours. Tauri includes this near the top of its own
; script, after Modern UI and before any page, which is what lets the settings
; below win. The pictures come from desktop/art.py.
;
; An update never shows any of it: Roam runs the installer with /P, which is a
; progress bar and nothing else.

!define ROAM_INK "070B0D"
!define ROAM_HI "E8EFF0"
!define ROAM_MID "9AAAB0"

!define MUI_BGCOLOR "${ROAM_INK}"
!define MUI_TEXTCOLOR "${ROAM_HI}"
!define MUI_HEADERIMAGE_RIGHT
; Tick boxes drawn plainly: the themed ones only come with black text.
!define MUI_FORCECLASSICCONTROLS
!define MUI_INSTFILESPAGE_COLORS "${ROAM_MID} 0C1215"

!define MUI_WELCOMEPAGE_TITLE "Roam, on your computer"
!define MUI_WELCOMEPAGE_TEXT "Your whole library, played straight from your Google Drive. Your phone can be off, or somewhere else.$\r$\n$\r$\nThis takes a few seconds and does not need an administrator.$\r$\n$\r$\nThe first time Roam opens, it asks you to sign in to Google."
!define MUI_FINISHPAGE_TITLE "Roam is ready"
!define MUI_FINISHPAGE_TEXT "You will find it in the Start menu. It keeps itself up to date: when there is a new version, a button for it appears at the top of the window."

; ---- fewer pages -----------------------------------------------------------
; Where a music player goes is not a question worth a page. /D= still answers it
; for anyone who minds.
!macroundef MUI_PAGE_DIRECTORY
!macro MUI_PAGE_DIRECTORY
  !undef MUI_PAGE_CUSTOMFUNCTION_PRE
!macroend

; On to the last page by itself, rather than a Next button under a full bar.
!macro NSIS_HOOK_PREINSTALL
  SetAutoClose true
!macroend

; ---- dark ------------------------------------------------------------------
; Dark title bar and buttons are Windows' own, asked for by number because they
; have no names. Where a Windows does not know them it says so and nothing
; changes, and light buttons on a dark page still read.
!macro RoamWindow UN
  Function ${UN}RoamWindow
    System::Call 'uxtheme::#135(i 2) i'
    System::Call 'dwmapi::DwmSetWindowAttribute(p $HWNDPARENT, i 20, *i 1, i 4) i'
    SetCtlColors $HWNDPARENT "${ROAM_HI}" "${ROAM_INK}"
    Push $0
    Push $1
    ; Next, Cancel, Back
    ${For} $1 1 3
      GetDlgItem $0 $HWNDPARENT $1
      System::Call 'uxtheme::#133(p r0, i 1) i'
      System::Call 'uxtheme::SetWindowTheme(p r0, w "DarkMode_Explorer", p 0) i'
      SetCtlColors $0 "" "${ROAM_INK}"
    ${Next}
    ; The three rules, and the installer-maker's name. Made nothing rather than
    ; hidden, because Modern UI shows them again as the pages turn.
    ${For} $1 1 5
      ${Switch} $1
        ${Case} 1
          GetDlgItem $0 $HWNDPARENT 1035
          ${Break}
        ${Case} 2
          GetDlgItem $0 $HWNDPARENT 1045
          ${Break}
        ${Case} 3
          GetDlgItem $0 $HWNDPARENT 1028
          ${Break}
        ${Case} 4
          GetDlgItem $0 $HWNDPARENT 1256
          ${Break}
        ${Case} 5
          GetDlgItem $0 $HWNDPARENT 1036
          ${Break}
      ${EndSwitch}
      System::Call 'user32::SetWindowPos(p r0, p 0, i 0, i 0, i 0, i 0, i 0x16) i'
    ${Next}
    Pop $1
    Pop $0
  FunctionEnd

  ; Everything on the page inside the window, whatever is on it. A control drawn
  ; by the theme ignores a colour, so the ones with text give up the theme.
  Function ${UN}RoamPage
    Push $0
    Push $1
    Push $2
    FindWindow $0 "#32770" "" $HWNDPARENT
    ${If} $0 <> 0
      SetCtlColors $0 "${ROAM_HI}" "${ROAM_INK}"
      FindWindow $1 "" "" $0
      ${DoWhile} $1 <> 0
        System::Call 'user32::GetClassName(p r1, t .r2, i 64)'
        ${If} $2 == "msctls_progress32"
          System::Call 'uxtheme::SetWindowTheme(p r1, w " ", w " ") i'
          SendMessage $1 ${PBM_SETBARCOLOR} 0 0x00BFD42D
          SendMessage $1 ${PBM_SETBKCOLOR} 0 0x002A261C
        ${Else}
          ${If} $2 == "Button"
            System::Call 'uxtheme::SetWindowTheme(p r1, w " ", w " ") i'
          ${EndIf}
          ${If} $2 != "SysListView32"
            SetCtlColors $1 "${ROAM_HI}" "${ROAM_INK}"
          ${EndIf}
        ${EndIf}
        FindWindow $1 "" "" $0 $1
      ${Loop}
      ; "Show details", over a list of one file. Only the working pages have it.
      GetDlgItem $1 $0 1027
      ${If} $1 <> 0
        ShowWindow $1 ${SW_HIDE}
      ${EndIf}
    ${EndIf}
    Pop $2
    Pop $1
    Pop $0
  FunctionEnd
!macroend
!define /ifndef PBM_SETBARCOLOR 0x409
!define /ifndef PBM_SETBKCOLOR 0x2001
!insertmacro RoamWindow ""
!insertmacro RoamWindow "un."

; The first page is followed by the work itself, so its button says so. This is
; for whichever page comes next, and that is the welcome.
Function RoamWelcome
  GetDlgItem $mui.Button.Next $HWNDPARENT 1
  SendMessage $mui.Button.Next ${WM_SETTEXT} 0 "STR:Install"
FunctionEnd
!define MUI_PAGE_CUSTOMFUNCTION_SHOW RoamWelcome

!define MUI_CUSTOMFUNCTION_GUIINIT RoamWindow
!define MUI_CUSTOMFUNCTION_UNGUIINIT un.RoamWindow

; The two pages that show the work being done.
!macroundef MUI_PAGE_INSTFILES
!macro MUI_PAGE_INSTFILES
  !define MUI_PAGE_CUSTOMFUNCTION_SHOW RoamPage
  !insertmacro MUI_PAGE_INIT
  !insertmacro MUI_PAGEDECLARATION_INSTFILES
!macroend
!macroundef MUI_UNPAGE_INSTFILES
!macro MUI_UNPAGE_INSTFILES
  !define MUI_PAGE_CUSTOMFUNCTION_SHOW un.RoamPage
  !insertmacro MUI_UNPAGE_INIT
  !insertmacro MUI_PAGEDECLARATION_INSTFILES
!macroend

!macroundef MUI_UNPAGE_CONFIRM
!macro MUI_UNPAGE_CONFIRM
  Function un.RoamConfirm
    Call un.ConfirmShow
    Call un.RoamPage
  FunctionEnd
  !undef MUI_PAGE_CUSTOMFUNCTION_SHOW
  !define MUI_PAGE_CUSTOMFUNCTION_SHOW un.RoamConfirm
  !insertmacro MUI_UNPAGE_INIT
  !insertmacro MUI_PAGEDECLARATION_CONFIRM
!macroend

; Tauri's "already installed" page has no hook of its own. The last thing it
; does before it is shown is to choose where the focus goes.
!undef NSD_SetFocus
!define NSD_SetFocus "!insertmacro RoamFocus "
!macro RoamFocus CONTROL
  System::Call "user32::SetFocus(p${CONTROL})"
  Call RoamPage
!macroend
