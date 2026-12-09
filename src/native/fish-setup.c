#ifndef UNICODE
#define UNICODE 1
#endif
#define _UNICODE
#define COBJMACROS
#ifndef _WIN32_WINNT
#define _WIN32_WINNT 0x0A00
#endif
#include <windows.h>
#include <shellapi.h>
#include <shlobj.h>
#include <shobjidl.h>
#include <objidl.h>
#include <msi.h>
#include <msiquery.h>
#include <tlhelp32.h>
#include <dwmapi.h>
#include <commctrl.h>
#include <oleacc.h>
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include "fish-setup-common.h"
#include "fish-user-launch.h"
#include "fish-setup-version.h"
#include "fish-image-check.h"
#include "fish-window-fade.h"
#include "fish-coast-theme.h"

/* Fresh installs are per-user; existing machine installs keep their scope for servicing. */
#define WIDTH 680
#define HEIGHT 216
#define RESULT (WM_APP+1)
#define PHASE (WM_APP+2)
#define PREPARING (WM_APP+3)
#define INSTALL 101
#define CANCEL 102
#define CHANGE 103
#define OPEN_APP 104
#define OPTIONS 106
#define MINIMIZE 107
#define DETAILS 108
#define COPY_DETAILS 109
#define RELOCATED (WM_APP+4)
#define FISH_UPGRADE L"{55B0674D-E226-46CB-852F-6BEDDD35A74B}"
static COLORREF background=RGB(17,21,25),panel=RGB(25,31,37),text=RGB(229,234,240),
    muted=RGB(154,167,180),accent=RGB(123,188,203),divider=RGB(53,66,79);
static unsigned option_paints=0;
typedef struct { char magic[16]; ULONGLONG length; BYTE hash[32]; } Footer;
_Static_assert(sizeof(Footer)==56,"Payload footer layout");
static HWND window,folder,change,install,cancel,open_app,options,minimize,description,progress_bar,details_button,copy_button;
static HFONT body_font,title_font,medium_font;
static HBRUSH field_brush;
static IAccPropServices *accessible_properties;
static UINT dpi=96;
static BOOL busy=FALSE,completed=FALSE,reboot=FALSE,updating=FALSE,registered_installation=FALSE;
static BOOL system_wide_mode=FALSE,elevated_autostart=FALSE,elevated_open_app=TRUE;
static WCHAR destination[32768],user_default_dest[32768],data_directory[32768];
static WCHAR status[512]=L"Ready to install for your Windows account.";
static WCHAR problem_path[MAX_PATH],quarantine_path[MAX_PATH];
static const WCHAR *problem_step;
static DWORD problem_code;
static BOOL can_retry;
static DWORD setup_result;
static DWORD parent_pid=0;
static HANDLE parent_process=NULL;
static HANDLE elevated_process=NULL;
static BOOL demo=FALSE,demo_error=FALSE,demo_launch_error=FALSE,expanded=FALSE,issue=FALSE,fatal=FALSE,contrast=FALSE;
static CoastTheme theme_override=COAST_AUTO;
static BOOL dark_theme;
static int progress_value=-1;
static HDC paint_dc=NULL;
static HBITMAP paint_image=NULL;
static HGDIOBJ paint_original=NULL;
static int paint_width=0,paint_height=0;
static ULONGLONG waiting_since;
static unsigned pulse=0;
static int px(int value) { return MulDiv(value,(int)dpi,96); }
#include "fish-setup-log.h"

static void reset_art(void);
static void colors(BOOL force_contrast) {
    BOOL high=coast_high_contrast();
    contrast=force_contrast || high;
    dark_theme=!contrast && coast_is_dark(theme_override,TRUE);
    background=contrast ? (high ? GetSysColor(COLOR_WINDOW) : RGB(255,255,255)) :
        dark_theme ? RGB(23,28,33) : RGB(229,247,240);
    panel=contrast ? background : dark_theme ? RGB(42,49,56) : RGB(251,255,253);
    text=contrast ? (high ? GetSysColor(COLOR_WINDOWTEXT) : RGB(0,0,0)) :
        dark_theme ? RGB(247,249,252) : RGB(19,38,43);
    muted=contrast ? text : dark_theme ? RGB(203,213,225) : RGB(40,71,79);
    accent=contrast ? text : dark_theme ? RGB(188,216,248) : RGB(66,51,122);
    divider=contrast ? text : dark_theme ? RGB(125,145,164) : RGB(104,144,146);
    if (field_brush) DeleteObject(field_brush);
    field_brush=CreateSolidBrush(panel);
    if (window) DwmSetWindowAttribute(window,20,&dark_theme,sizeof(dark_theme));
    reset_art();
}
static void control_ground(HWND,HDC);
static void coast_text(HDC dc,const WCHAR *s,RECT r,UINT flags,COLORREF ink) {
    SetBkMode(dc,TRANSPARENT);
    SetTextColor(dc,ink); DrawTextW(dc,s,-1,&r,flags);
}
static void paint_option(HWND control,HDC dc) {
    RECT rect; GetClientRect(control,&rect);
    BOOL enabled=IsWindowEnabled(control),checked=SendMessageW(control,BM_GETCHECK,0,0)==BST_CHECKED;
    UINT state=(UINT)SendMessageW(control,BM_GETSTATE,0,0);
    control_ground(control,dc);
    RECT box={px(1),max(1,(rect.bottom-px(15))/2),px(16),max(1,(rect.bottom-px(15))/2)+px(15)};
    HBRUSH brush=CreateSolidBrush(checked ? accent : panel); FillRect(dc,&box,brush); DeleteObject(brush);
    brush=CreateSolidBrush(enabled ? (checked ? accent : divider) : muted); FrameRect(dc,&box,brush); DeleteObject(brush);
    if (checked) {
        HPEN pen=CreatePen(PS_SOLID,max(1,px(2)),contrast ? background : dark_theme ? RGB(20,37,55) : RGB(255,255,255));
        HGDIOBJ old=SelectObject(dc,pen);
        MoveToEx(dc,box.left+px(3),box.top+px(7),NULL);
        LineTo(dc,box.left+px(6),box.top+px(10)); LineTo(dc,box.left+px(12),box.top+px(4));
        SelectObject(dc,old); DeleteObject(pen);
    }
    WCHAR value[160]; GetWindowTextW(control,value,160);
    RECT label=rect; label.left=px(22); label.right-=px(2);
    SelectObject(dc,body_font); coast_text(dc,value,label,DT_LEFT|DT_VCENTER|DT_SINGLELINE,enabled ? text : muted);
    if ((state&BST_FOCUS) && !(SendMessageW(control,WM_QUERYUISTATE,0,0)&UISF_HIDEFOCUS)) DrawFocusRect(dc,&label);
    option_paints++;
}
static LRESULT CALLBACK option_procedure(HWND control,UINT message,WPARAM wp,LPARAM lp,UINT_PTR id,DWORD_PTR data) {
    (void)id; (void)data;
    if (message==WM_PAINT) {
        PAINTSTRUCT paint; HDC dc=BeginPaint(control,&paint); paint_option(control,dc); EndPaint(control,&paint); return 0;
    }
    if (message==WM_PRINTCLIENT) { paint_option(control,(HDC)wp); return 0; }
    if (message==WM_ERASEBKGND) return 1;
    if (message==WM_NCDESTROY) RemoveWindowSubclass(control,option_procedure,1);
    /* The native BUTTON still owns check state, Space, mnemonics, focus and UI Automation. */
    return DefSubclassProc(control,message,wp,lp);
}
static void label(HDC dc,const WCHAR *value,int x,int y,int width,int height,COLORREF color,HFONT font,UINT flags) {
    RECT rect={px(x),px(y),px(x+width),px(y+height)};
    SelectObject(dc,font); coast_text(dc,value,rect,flags,color);
}
#include "fish-setup-ui.h"
/* The MSI and its footer are appended to setup. Signing the finished file adds a certificate table after
   them, padded to eight bytes, so the footer is looked for where the signed content ends. */
static BOOL payload_end(HANDLE input,ULONGLONG *end) {
    LARGE_INTEGER size,at={0}; IMAGE_DOS_HEADER dos; IMAGE_NT_HEADERS64 nt; DWORD got;
    if (!GetFileSizeEx(input,&size)) return FALSE;
    *end=(ULONGLONG)size.QuadPart;
    if (!SetFilePointerEx(input,at,NULL,FILE_BEGIN) || !ReadFile(input,&dos,sizeof(dos),&got,NULL) || got!=sizeof(dos)
            || dos.e_magic!=IMAGE_DOS_SIGNATURE || dos.e_lfanew<=0) return TRUE;
    at.QuadPart=dos.e_lfanew;
    if (!SetFilePointerEx(input,at,NULL,FILE_BEGIN) || !ReadFile(input,&nt,sizeof(nt),&got,NULL) || got!=sizeof(nt)
            || nt.Signature!=IMAGE_NT_SIGNATURE || nt.OptionalHeader.Magic!=IMAGE_NT_OPTIONAL_HDR64_MAGIC
            || nt.OptionalHeader.NumberOfRvaAndSizes<=IMAGE_DIRECTORY_ENTRY_SECURITY) return TRUE;
    IMAGE_DATA_DIRECTORY table=nt.OptionalHeader.DataDirectory[IMAGE_DIRECTORY_ENTRY_SECURITY];
    if (!table.VirtualAddress && !table.Size) return TRUE;
    /* The certificate table is addressed by file offset and is the last thing in the file. */
    if ((ULONGLONG)table.VirtualAddress+table.Size!=(ULONGLONG)size.QuadPart) return FALSE;
    *end=table.VirtualAddress; return TRUE;
}
/* Where the footer says the MSI is, without yet checking the MSI against it. */
static BOOL payload_footer(HANDLE input,Footer *footer,ULONGLONG *offset) {
    ULONGLONG end; LARGE_INTEGER position; DWORD got;
    if (!payload_end(input,&end)) return FALSE;
    for (ULONGLONG padding=0;padding<8;padding++) {
        if (end<sizeof(*footer)+padding) return FALSE;
        position.QuadPart=(LONGLONG)(end-padding-sizeof(*footer));
        if (!SetFilePointerEx(input,position,NULL,FILE_BEGIN) || !ReadFile(input,footer,sizeof(*footer),&got,NULL)
                || got!=sizeof(*footer)) return FALSE;
        if (memcmp(footer->magic,"FishMsiPayload1",16)) continue;
        if (footer->length<1024 || footer->length>128ULL*1024*1024 || footer->length>(ULONGLONG)position.QuadPart) return FALSE;
        *offset=(ULONGLONG)position.QuadPart-footer->length;
        return TRUE;
    }
    return FALSE;
}
static BOOL payload(HANDLE input,Footer *footer,ULONGLONG *offset) {
    BYTE actual[32];
    return payload_footer(input,footer,offset) && fish_hash(input,*offset,footer->length,actual) && !memcmp(actual,footer->hash,32);
}
static DWORD close_grace=8000,exit_grace=5000;
static BOOL CALLBACK ask_to_close(HWND hwnd,LPARAM pid) {
    DWORD owner=0;
    if (GetWindowThreadProcessId(hwnd,&owner) && owner==(DWORD)pid && IsWindowVisible(hwnd) && !GetWindow(hwnd,GW_OWNER))
        PostMessageW(hwnd,WM_CLOSE,0,0);
    return TRUE;
}
static BOOL fish_program(const WCHAR *relative);
static BOOL inside_folder(const WCHAR *path,const WCHAR *folder) {
    size_t n=wcslen(folder);
    return !_wcsnicmp(path,folder,n) && path[n]==L'\\' && fish_program(path+n+1);
}
/* An administrator may end another account's programs only after enabling the right to. */
static void reach_other_accounts(void) {
    HANDLE token; TOKEN_PRIVILEGES rights={.PrivilegeCount=1};
    if (!OpenProcessToken(GetCurrentProcess(),TOKEN_ADJUST_PRIVILEGES,&token)) return;
    rights.Privileges[0].Attributes=SE_PRIVILEGE_ENABLED;
    if (LookupPrivilegeValueW(NULL,L"SeDebugPrivilege",&rights.Privileges[0].Luid)) AdjustTokenPrivileges(token,FALSE,&rights,0,NULL,NULL);
    CloseHandle(token);
}
/* Fish programs that were started from the folder. Without administrator rights these are the ones of this
   Windows sign-in only; with them, Fish left open in the folder by another signed-in account counts too,
   because it holds the same files. Other programs in the folder are never touched.
   A Fish.exe of this sign-in that cannot be inspected or ended is reported through `opaque`. */
static int running_from(const WCHAR *folder,HANDLE found[],int capacity,BOOL *opaque) {
    BOOL everyone=IsUserAnAdmin();
    if (everyone) reach_other_accounts();
    HANDLE snapshot=CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS,0);
    *opaque=snapshot==INVALID_HANDLE_VALUE;
    if (*opaque) return 0;
    WCHAR *path=HeapAlloc(GetProcessHeap(),0,32768*sizeof(WCHAR));
    if (!path) { CloseHandle(snapshot); *opaque=TRUE; return 0; }
    DWORD session=0,self=GetCurrentProcessId(); ProcessIdToSessionId(self,&session);
    PROCESSENTRY32W entry={0}; entry.dwSize=sizeof(entry);
    int count=0;
    if (Process32FirstW(snapshot,&entry)) do {
        DWORD other=session,size=32768;
        if (entry.th32ProcessID==self) continue;
        BOOL theirs=!ProcessIdToSessionId(entry.th32ProcessID,&other) || other!=session;
        if (theirs && !everyone) continue;
        HANDLE process=OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION|PROCESS_TERMINATE|SYNCHRONIZE,FALSE,entry.th32ProcessID);
        if (!process) {
            /* Another account's Fish that cannot even be looked at is most likely its own copy, elsewhere. */
            if (theirs || _wcsicmp(entry.szExeFile,L"Fish.exe")) continue;
            HANDLE limited=OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION,FALSE,entry.th32ProcessID);
            if (!limited || !QueryFullProcessImageNameW(limited,0,path,&size) || inside_folder(path,folder)) *opaque=TRUE;
            if (limited) CloseHandle(limited);
            continue;
        }
        if (QueryFullProcessImageNameW(process,0,path,&size) && inside_folder(path,folder)
                && WaitForSingleObject(process,0)==WAIT_TIMEOUT) {
            if (theirs) setup_log(L"Fish is also open in this folder under another Windows sign-in (session %lu); it is closed too",(unsigned long)other);
            if (count<capacity) { found[count++]=process; continue; }
            *opaque=TRUE;
        }
        CloseHandle(process);
    } while (Process32NextW(snapshot,&entry));
    HeapFree(GetProcessHeap(),0,path);
    CloseHandle(snapshot); return count;
}
/* Fish saves its workspace when its windows close, so it is asked to close first and only ended if it
   is still there afterwards. Setup does this itself instead of sending the user to do it. */
static DWORD stop_running(const WCHAR *folder) {
    HANDLE found[MAXIMUM_WAIT_OBJECTS]; BOOL opaque=FALSE;
    int count=running_from(folder,found,MAXIMUM_WAIT_OBJECTS,&opaque);
    if (count) {
        setup_log(L"Closing %d Fish program(s) running from %ls",count,folder);
        if (window) PostMessageW(window,PHASE,5,0);
        for (int i=0;i<count;i++) EnumWindows(ask_to_close,(LPARAM)GetProcessId(found[i]));
        if (WaitForMultipleObjects((DWORD)count,found,TRUE,close_grace)!=WAIT_OBJECT_0) {
            setup_log(L"Fish did not close when asked; it is ended");
            for (int i=0;i<count;i++) if (WaitForSingleObject(found[i],0)==WAIT_TIMEOUT) TerminateProcess(found[i],1);
            WaitForMultipleObjects((DWORD)count,found,TRUE,exit_grace);
        }
        for (int i=0;i<count;i++) CloseHandle(found[i]);
        count=running_from(folder,found,MAXIMUM_WAIT_OBJECTS,&opaque);
        for (int i=0;i<count;i++) CloseHandle(found[i]);
    }
    return count || opaque ? ERROR_SHARING_VIOLATION : ERROR_SUCCESS;
}
static BOOL directory_ok(const WCHAR *path) {
    if (wcslen(path)<4 || wcslen(path)>32700 || path[1]!=L':' || path[2]!=L'\\') return FALSE;
    WCHAR search[32768],fish[32768];
    swprintf(search,32768,L"%ls\\*",path); swprintf(fish,32768,L"%ls\\Fish.exe",path);
    if (GetFileAttributesW(fish)!=INVALID_FILE_ATTRIBUTES) return TRUE;
    WIN32_FIND_DATAW entry;
    HANDLE found=FindFirstFileW(search,&entry);
    if (found==INVALID_HANDLE_VALUE) return GetLastError()==ERROR_FILE_NOT_FOUND || GetLastError()==ERROR_PATH_NOT_FOUND;
    BOOL empty=TRUE;
    do { if (wcscmp(entry.cFileName,L".") && wcscmp(entry.cFileName,L"..")) { empty=FALSE; break; } } while (FindNextFileW(found,&entry));
    FindClose(found); return empty;
}
static void normalize_destination(void) {
    size_t size=wcslen(destination);
    while (size>3 && destination[size-1]==L'\\') destination[--size]=0;
}
static BOOL unused_location(const WCHAR *base) {
    if (wcslen(base)>32600) return FALSE;
    for (int attempt=0;attempt<32;attempt++) {
        if (!attempt) swprintf(destination,32768,L"%ls\\Fish",base);
        else if (attempt==1) swprintf(destination,32768,L"%ls\\Fish-installed",base);
        else swprintf(destination,32768,L"%ls\\Fish-installed-%d",base,attempt);
        if (GetFileAttributesW(destination)==INVALID_FILE_ATTRIBUTES) {
            DWORD error=GetLastError();
            if (error==ERROR_FILE_NOT_FOUND || error==ERROR_PATH_NOT_FOUND) return TRUE;
            return FALSE;
        }
    }
    return FALSE;
}
static BOOL location_test(void) {
    WCHAR temp[MAX_PATH],root[MAX_PATH],first[MAX_PATH],second[MAX_PATH],guid_text[40]; GUID guid;
    if (!GetTempPathW(MAX_PATH,temp) || FAILED(CoCreateGuid(&guid))) return FALSE;
    StringFromGUID2(&guid,guid_text,40);
    if (wcslen(temp)+wcslen(guid_text)+30>=MAX_PATH) return FALSE;
    swprintf(root,MAX_PATH,L"%lsFish-setup-fixture-%ls",temp,guid_text);
    if (!CreateDirectoryW(root,NULL)) return FALSE;
    swprintf(first,MAX_PATH,L"%ls\\Fish",root); swprintf(second,MAX_PATH,L"%ls\\Fish-installed",root);
    BOOL valid=CreateDirectoryW(first,NULL) && CreateDirectoryW(second,NULL) && unused_location(root);
    if (valid) {
        WCHAR expected[MAX_PATH]; swprintf(expected,MAX_PATH,L"%ls\\Fish-installed-2",root);
        valid=!wcscmp(destination,expected);
    }
    RemoveDirectoryW(second); RemoveDirectoryW(first); RemoveDirectoryW(root); return valid;
}
static void trim_trailing_slash(WCHAR *s) {
    size_t n=wcslen(s);
    while (n>3 && (s[n-1]==L'\\' || s[n-1]==L'/')) s[--n]=0;
}
static BOOL version_ok(const WCHAR *path) {
    DWORD ignored=0,size=GetFileVersionInfoSizeW(path,&ignored);
    void *info=size ? HeapAlloc(GetProcessHeap(),0,size) : NULL;
    if (!info) return FALSE;
    VS_FIXEDFILEINFO *fixed=NULL; UINT length=0;
    BOOL result=GetFileVersionInfoW(path,0,size,info) && VerQueryValueW(info,L"\\",(void **)&fixed,&length) && length>=sizeof(*fixed);
    if (result) {
        WCHAR value[40]; swprintf(value,40,L"%u.%u.%u",HIWORD(fixed->dwProductVersionMS),LOWORD(fixed->dwProductVersionMS),HIWORD(fixed->dwProductVersionLS));
        result=!wcscmp(value,FISH_VERSION);
    }
    HeapFree(GetProcessHeap(),0,info); return result;
}
#include "fish-setup-repair.h"
static BOOL unsuitable_folder(DWORD code) {
    return code==ERROR_DIR_NOT_EMPTY || code==ERROR_DIRECTORY || code==ERROR_REPARSE_POINT_ENCOUNTERED
        || code==ERROR_TOO_MANY_LINKS || code==ERROR_BAD_PATHNAME;
}
static BOOL passing_failure(DWORD code) {
    return code==ERROR_INSTALL_FAILURE || code==ERROR_PRODUCT_VERSION || code==ERROR_SHARING_VIOLATION
        || code==ERROR_LOCK_VIOLATION || code==ERROR_ACCESS_DENIED;
}
static DWORD retry_pause=2000;
/* Everything setup can settle on its own is settled here, before anything is shown as a problem. */
/* An attempt that found Fish already installed elsewhere has moved to that folder and asks to be run again. */
static DWORD followed(DWORD (*attempt)(void)) {
    DWORD result=attempt();
    for (int again=0;result==ERROR_RETRY && again<3;again++) result=attempt();
    return result==ERROR_RETRY ? ERROR_BAD_CONFIGURATION : result;
}
static DWORD install_resolved(DWORD (*attempt)(void)) {
    DWORD result=followed(attempt);
    if (unsuitable_folder(result) && !system_wide_mode && !registered_installation && !*quarantine_path) {
        /* The chosen folder belongs to something else, or cannot hold an installation. Leave it exactly
           as it is and install in a new folder inside it, or in the standard place. */
        WCHAR *chosen=HeapAlloc(GetProcessHeap(),0,32768*sizeof(WCHAR));
        if (chosen) {
            wcscpy(chosen,destination);
            PWSTR local=NULL;
            BOOL inside=result==ERROR_DIR_NOT_EMPTY || result==ERROR_DIRECTORY;
            BOOL moved=inside ? unused_location(chosen)
                : SUCCEEDED(SHGetKnownFolderPath(&FOLDERID_LocalAppData,0,NULL,&local)) && unused_location(local);
            if (local) CoTaskMemFree(local);
            if (moved) {
                normalize_destination();
                setup_log(L"%ls cannot hold an installation (code %lu); Fish goes to %ls instead",chosen,(unsigned long)result,destination);
                if (window) PostMessageW(window,RELOCATED,0,0);
                result=followed(attempt);
            } else wcscpy(destination,chosen);
            HeapFree(GetProcessHeap(),0,chosen);
        }
    }
    for (int again=0;again<2 && passing_failure(result);again++) {
        setup_log(L"The attempt ended with code %lu; trying again",(unsigned long)result);
        if (window) PostMessageW(window,PHASE,4,0);
        Sleep(retry_pause);
        result=followed(attempt);
    }
    return result;
}
static DWORD WINAPI install_worker(void *unused) {
    (void)unused; PostMessageW(window,RESULT,install_resolved(run_msi),0); return 0;
}
static DWORD elevate_for_all_users(void) {
    WCHAR self[32768],*params=HeapAlloc(GetProcessHeap(),HEAP_ZERO_MEMORY,32768*sizeof(WCHAR));
    if (!params) return ERROR_OUTOFMEMORY;
    DWORD len=GetModuleFileNameW(NULL,self,32768);
    if (!len || len>=32768) { HeapFree(GetProcessHeap(),0,params); return ERROR_BAD_PATHNAME; }
    wcscpy(params,L"--elevated-all-users ");
    if (!fish_quote(params,32768,destination) || wcslen(params)+20>=32768) {
        HeapFree(GetProcessHeap(),0,params); return ERROR_BAD_PATHNAME;
    }
    wcscat(params,L" --worker");
    SHELLEXECUTEINFOW sei={0};
    sei.cbSize=sizeof(sei);
    sei.hwnd=window;
    sei.lpVerb=L"runas";
    sei.lpFile=self;
    sei.lpParameters=params;
    sei.fMask=SEE_MASK_NOCLOSEPROCESS|SEE_MASK_NOASYNC;
    sei.nShow=SW_HIDE;
    DWORD error=ERROR_SUCCESS;
    if (!ShellExecuteExW(&sei)) { error=GetLastError(); if (!error) error=ERROR_ACCESS_DENIED; }
    else if (!sei.hProcess) error=ERROR_INVALID_HANDLE;
    else elevated_process=sei.hProcess;
    HeapFree(GetProcessHeap(),0,params);
    return error;
}
static void reset_location_issue(void) {
    if (!issue) return;
    issue=can_retry=FALSE;
    SetWindowTextW(install,L"Install");
}
static void start_install(void) {
    if (busy || completed || finishing || parent_process || fatal) return;
    GetWindowTextW(folder,destination,32768);
    normalize_destination();
    busy=TRUE; issue=can_retry=FALSE; pulse=0;
    issue_at(L"Start Windows Installer",destination,0);
    stop_frames(); motion=(FillMotion){0}; reset_art(); set_progress(-1);
    wcscpy(status,L"Verifying the installer\u2026");
    layout();
    if (demo) return;
    if (system_wide_mode && !IsUserAnAdmin()) {
        issue_at(L"Request administrator permission",destination,0);
        setup_log(L"This Fish is installed for all users. The part that needs an administrator keeps its own log under the Windows folder, in Logs\\Fish");
        DWORD error=elevate_for_all_users();
        if (error) PostMessageW(window,RESULT,error,0);
        else { wcscpy(status,L"Servicing the existing installation\u2026"); SetWindowTextW(description,status); }
        return;
    }
    HANDLE worker=CreateThread(NULL,0,install_worker,NULL,0,NULL);
    if (worker) CloseHandle(worker);
    else PostMessageW(window,RESULT,GetLastError(),0);
}
static BOOL launch_app(void) {
    if (demo_launch_error) {
        demo_launch_error=FALSE;
        wcscpy(status,L"Installed. Open Fish from the Start menu or retry here (preview).");
        return FALSE;
    }
    if (demo) return TRUE;
    HRESULT result=E_OUTOFMEMORY;
    WCHAR *memory=HeapAlloc(GetProcessHeap(),HEAP_ZERO_MEMORY,2*32768*sizeof(WCHAR));
    if (!memory) goto failed;
    WCHAR *path=memory,*command=memory+32768;
    swprintf(path,32768,L"%ls\\Fish.exe",destination);
    if (!version_ok(path)) {result=HRESULT_FROM_WIN32(ERROR_PRODUCT_VERSION); goto failed;}
    if (!fish_quote(command,32768,path)) {result=E_INVALIDARG; goto failed;}
    WCHAR *arguments=command+wcslen(command);
    if (*data_directory) {
        if (wcslen(command)+13>=32768) {result=E_INVALIDARG; goto failed;}
        wcscat(command,L" --data-dir "); arguments++;
        if (!fish_quote(command,32768,data_directory)) {result=E_INVALIDARG; goto failed;}
    }
    BOOL elevated;
    if (!fish_elevation(GetCurrentProcess(),&elevated)) {result=E_ACCESSDENIED; goto failed;}
    if (elevated) result=fish_open_from_desktop(path,arguments,destination);
    else {
        STARTUPINFOW startup={.cb=sizeof(startup)}; PROCESS_INFORMATION process={0};
        if (!CreateProcessW(path,command,NULL,NULL,FALSE,0,NULL,destination,&startup,&process)) result=HRESULT_FROM_WIN32(GetLastError());
        else {CloseHandle(process.hThread); CloseHandle(process.hProcess); result=S_OK;}
    }
    if (result==S_OK) {HeapFree(GetProcessHeap(),0,memory); return TRUE;}
failed:
    if (memory) HeapFree(GetProcessHeap(),0,memory);
    swprintf(status,512,L"Installed. Open Fish from the Start menu or retry here (0x%08lX).",(unsigned long)result);
    return FALSE;
}
static BOOL finish_launch(DWORD result,BOOL update,BOOL requested,BOOL (*launch)(void)) {
    return result==ERROR_SUCCESS && ((!update && !requested) || launch());
}
static BOOL launch_after_wash,parent_ended;
static ULONGLONG closing_since;
static void close_coast(HWND hwnd) {
    if (closing_since) return;
    stop_frames();
    if (!begin_exit_fade(hwnd,motion_enabled && !contrast,&closing_since)) DestroyWindow(hwnd);
}
static void end_wash(HWND hwnd) {
    finishing=FALSE;
    if (finish_launch(ERROR_SUCCESS,updating,launch_after_wash,launch_app)) { close_coast(hwnd); return; }
    issue=TRUE; SetWindowTextW(install,L"Open Fish"); layout(); SetFocus(install);
}
static void show_completion(void) {
    busy=FALSE; completed=TRUE;
    reboot=setup_result==ERROR_SUCCESS_REBOOT_REQUIRED;
    /* A verified install has already removed the files it set aside, so only a restart is left to mention. */
    issue=reboot;
    wcscpy(status,reboot ? L"Installed. Restart Windows before opening Fish." :
        updating ? L"Fish " FISH_VERSION L" is up to date." : L"Fish " FISH_VERSION L" is installed.");
    SetWindowTextW(install,L"Open Fish");
    set_progress(100);
    if (issue) finishing=FALSE;
    stop_frames(); layout();
    if (issue && IsWindowVisible(window)) SetFocus(IsWindowVisible(install) ? install : details_button);
}
static void begin_wash(BOOL requested) {
    launch_after_wash=requested; finishing=TRUE; submerged_at=0;
    finish_start=GetTickCount64(); finish_from=motion.shown; motion.goal=1;
    layout(); advance_frame(frame_timer);
}
static int completion_attempts;
static BOOL completion_success;
static BOOL completion_launch(void) { completion_attempts++; return completion_success; }
static BOOL completion_test(void) {
    completion_attempts=0; completion_success=TRUE;
    DWORD failures[]={ERROR_INSTALL_FAILURE,ERROR_INSTALL_USEREXIT,ERROR_SUCCESS_REBOOT_REQUIRED,ERROR_INSTALL_ALREADY_RUNNING,ERROR_PRODUCT_VERSION};
    for (int i=0;i<5;i++) if (finish_launch(failures[i],TRUE,TRUE,completion_launch)) return FALSE;
    if (completion_attempts || !finish_launch(ERROR_SUCCESS,FALSE,FALSE,completion_launch) || completion_attempts) return FALSE;
    if (!finish_launch(ERROR_SUCCESS,FALSE,TRUE,completion_launch) || completion_attempts!=1) return FALSE;
    if (!finish_launch(ERROR_SUCCESS,TRUE,FALSE,completion_launch) || completion_attempts!=2) return FALSE;
    completion_success=FALSE;
    if (finish_launch(ERROR_SUCCESS,TRUE,TRUE,completion_launch) || completion_attempts!=3) return FALSE;
    completion_success=TRUE;
    return finish_launch(ERROR_SUCCESS,TRUE,TRUE,completion_launch) && completion_attempts==4;
}
static void select_folder(const WCHAR *path) {
    WCHAR previous[MAX_PATH];
    wcsncpy(previous,destination,MAX_PATH-1); previous[MAX_PATH-1]=0;
    wcscpy(destination,path); normalize_destination();
    SetWindowTextW(folder,destination);
    if (_wcsicmp(previous,destination)) reset_location_issue();
    layout();
}
static void browse(void) {
    if (demo) {
        /* Don't even create a shell picker (it can persist its last visited folder). */
        select_folder(L"C:\\Example\\Fish"); return;
    }
    IFileDialog *picker=NULL;
    if (SUCCEEDED(CoCreateInstance(&CLSID_FileOpenDialog,NULL,CLSCTX_INPROC_SERVER,&IID_IFileDialog,(void **)&picker))) {
        IFileDialog_SetOptions(picker,FOS_PICKFOLDERS|FOS_FORCEFILESYSTEM|FOS_PATHMUSTEXIST);
        IFileDialog_SetTitle(picker,L"Choose where to install Fish");
        if (SUCCEEDED(IFileDialog_Show(picker,window))) {
            IShellItem *item=NULL;
            if (SUCCEEDED(IFileDialog_GetResult(picker,&item))) {
                PWSTR path=NULL;
                if (SUCCEEDED(IShellItem_GetDisplayName(item,SIGDN_FILESYSPATH,&path))) {
                    /* A folder that already holds other files gets a Fish folder of its own inside it. */
                    if (directory_ok(path)) select_folder(path);
                    else if (unused_location(path)) {
                        WCHAR *inside=_wcsdup(destination);
                        if (inside) { select_folder(inside); free(inside); }
                    }
                    CoTaskMemFree(path);
                }
                IShellItem_Release(item);
            }
        }
        IFileDialog_Release(picker);
    }
}
static void installed_location(void) {
    PWSTR local=NULL;
    if (SUCCEEDED(SHGetKnownFolderPath(&FOLDERID_LocalAppData,0,NULL,&local))) {
        swprintf(user_default_dest,32768,L"%ls\\Fish",local);
        if (!elevated_autostart) wcscpy(destination,user_default_dest);
        CoTaskMemFree(local);
    }
    if (elevated_autostart) {
        normalize_destination();
        return;
    }
    /* With more than one Fish on record, an update belongs to the one that started it; otherwise this
       account's own installation comes before one for all users. */
    WCHAR product[39],running[MAX_PATH]=L""; DWORD index=0; int best=0;
    if (parent_pid) {
        HANDLE parent=OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION,FALSE,parent_pid); DWORD size=MAX_PATH;
        if (parent) {
            WCHAR *name;
            if (QueryFullProcessImageNameW(parent,0,running,&size) && (name=wcsrchr(running,L'\\'))) *name=0; else *running=0;
            CloseHandle(parent);
        }
    }
    while (MsiEnumRelatedProductsW(FISH_UPGRADE,0,index++,product)==ERROR_SUCCESS) {
        DWORD length=32767; WCHAR location[32768];
        if (MsiGetProductInfoW(product,INSTALLPROPERTY_INSTALLLOCATION,location,&length)==ERROR_SUCCESS && *location) {
            WCHAR per_machine[16]=L""; DWORD pm_len=15;
            BOOL machine=MsiGetProductInfoW(product,INSTALLPROPERTY_ASSIGNMENTTYPE,per_machine,&pm_len)==ERROR_SUCCESS && per_machine[0]==L'1';
            trim_trailing_slash(location);
            int rank=*running && !_wcsicmp(location,running) ? 3 : machine ? 1 : 2;
            if (rank<=best) continue;
            best=rank;
            wcscpy(destination,location); registered_installation=TRUE; system_wide_mode=machine;
        }
    }
    if (updating && !registered_installation) {
        if (SUCCEEDED(SHGetKnownFolderPath(&FOLDERID_LocalAppData,0,NULL,&local))) {
            if (!unused_location(local)) *destination=0;
            CoTaskMemFree(local);
        } else *destination=0;
    }
    normalize_destination();
    trim_trailing_slash(user_default_dest);
}
static BOOL copy_details(HWND hwnd,const WCHAR *message) {
    size_t bytes=(wcslen(message)+1)*sizeof(WCHAR);
    HGLOBAL data=GlobalAlloc(GMEM_MOVEABLE,bytes);
    if (!data) return FALSE;
    void *buffer=GlobalLock(data);
    if (buffer) {
        memcpy(buffer,message,bytes); GlobalUnlock(data);
        if (OpenClipboard(hwnd)) {
            BOOL copied=EmptyClipboard() && SetClipboardData(CF_UNICODETEXT,data);
            CloseClipboard();
            if (copied) return TRUE;
        }
    }
    GlobalFree(data); return FALSE;
}
static void details_text(WCHAR message[2000]) {
    WCHAR explanation[330],setup_path[MAX_PATH]=L"",transaction[80]=L"";
    if (!*problem_path) GetModuleFileNameW(NULL,setup_path,MAX_PATH);
    DWORD code=problem_code ? problem_code : setup_result;
    DWORD chars=FormatMessageW(FORMAT_MESSAGE_FROM_SYSTEM|FORMAT_MESSAGE_IGNORE_INSERTS,NULL,code,0,
            explanation,330,NULL);
    if (chars) while (chars && (explanation[chars-1]==L'\r' || explanation[chars-1]==L'\n')) explanation[--chars]=0;
    else wcscpy(explanation,L"Windows did not provide an additional description.");
    if (problem_code && setup_result && problem_code!=setup_result)
        swprintf(transaction,80,L"\nOriginal setup result: %lu (0x%08lX)",(unsigned long)setup_result,(unsigned long)setup_result);
    swprintf(message,2000,L"%ls\n\nStep: %ls\nPath: %.259ls\nWindows code: %lu (0x%08lX)\n%ls%ls%ls%ls%ls%ls",
        status,problem_step ? problem_step : L"Run Windows Installer",
        *problem_path ? problem_path : setup_path,(unsigned long)code,(unsigned long)code,explanation,transaction,
        *quarantine_path ? L"\n\nOriginal files kept at:\n" : L"",quarantine_path,
        *log_path ? L"\n\nSetup log:\n" : L"",log_path);
}
static LRESULT CALLBACK procedure(HWND hwnd,UINT message,WPARAM wp,LPARAM lp) {
    switch (message) {
        case WM_CREATE: {
            #define BUTTON(id,name,kind) CreateWindowW(L"BUTTON",name,WS_CHILD|WS_CLIPSIBLINGS|WS_TABSTOP|kind,0,0,0,0,hwnd,(HMENU)id,NULL,NULL)
            minimize=BUTTON(MINIMIZE,L"Minimize",BS_PUSHBUTTON);
            cancel=BUTTON(CANCEL,L"Close",BS_PUSHBUTTON);
            options=BUTTON(OPTIONS,L"Installation options",BS_PUSHBUTTON);
            folder=CreateWindowExW(0,L"EDIT",destination,WS_CHILD|WS_TABSTOP|ES_AUTOHSCROLL|ES_READONLY,0,0,0,0,hwnd,NULL,NULL,NULL);
            change=BUTTON(CHANGE,L"Change\u2026",BS_PUSHBUTTON);
            open_app=BUTTON(OPEN_APP,L"Open Fish when finished",BS_AUTOCHECKBOX);
            install=BUTTON(INSTALL,L"Install",BS_PUSHBUTTON);
            details_button=BUTTON(DETAILS,L"Details",BS_PUSHBUTTON);
            copy_button=BUTTON(COPY_DETAILS,L"Copy details",BS_PUSHBUTTON);
            #undef BUTTON
            description=CreateWindowW(L"STATIC",L"",WS_CHILD|SS_OWNERDRAW,0,0,0,0,hwnd,NULL,NULL,NULL);
            progress_bar=CreateWindowW(PROGRESS_CLASSW,L"Installation progress",WS_CHILD|WS_CLIPSIBLINGS|PBS_MARQUEE,0,0,0,0,hwnd,NULL,NULL,NULL);
            HWND buttons[]={change,options,install,cancel,minimize,details_button,copy_button};
            for (unsigned i=0;i<sizeof(buttons)/sizeof(buttons[0]);i++)
                if (!buttons[i] || !SetWindowSubclass(buttons[i],skin_proc,2,0)) return -1;
            if (!folder || !description || !progress_bar || !SetWindowSubclass(description,skin_proc,3,0)
                    || !SetWindowSubclass(progress_bar,skin_proc,3,0)) return -1;
            if (!open_app || !SetWindowSubclass(open_app,option_procedure,1,0)) return -1;
            SendMessageW(open_app,BM_SETCHECK,elevated_open_app ? BST_CHECKED : BST_UNCHECKED,0);
            SetTimer(hwnd,1,90,NULL); return 0;
        }
        case WM_CTLCOLORSTATIC:
            if ((HWND)lp!=folder) { SetBkMode((HDC)wp,TRANSPARENT); return (LRESULT)GetStockObject(HOLLOW_BRUSH); }
            /* The read-only edit receives WM_CTLCOLORSTATIC, too. */
            SetTextColor((HDC)wp,text); SetBkColor((HDC)wp,panel); return (LRESULT)field_brush;
        case WM_CTLCOLOREDIT: SetTextColor((HDC)wp,text); SetBkColor((HDC)wp,panel); return (LRESULT)field_brush;
        case WM_DRAWITEM: {
            DRAWITEMSTRUCT *item=(DRAWITEMSTRUCT *)lp;
            if (item->hwndItem==description && window) { paint_readout(description,item->hDC); return TRUE; }
            break;
        }
        case WM_SYSCOLORCHANGE:
        case WM_SETTINGCHANGE:
        case WM_THEMECHANGED:
            colors(FALSE); motion_preference(); RedrawWindow(hwnd,NULL,NULL,RDW_INVALIDATE|RDW_ALLCHILDREN); return 0;
        case WM_WINDOWPOSCHANGED: {
            LRESULT res=DefWindowProcW(hwnd,message,wp,lp);
            sync_frames(); return res;
        }
        case WM_NCHITTEST: {
            POINT p={(short)LOWORD(lp),(short)HIWORD(lp)}; ScreenToClient(hwnd,&p);
            if (p.y>=0 && p.y<px(33) && p.x>=0 && p.x<px(WIDTH-68)) return HTCAPTION;
            break;
        }
        case WM_ERASEBKGND: return 1;
        case WM_PRINT:
        case WM_PRINTCLIENT: {
            RECT r; GetClientRect(hwnd,&r);
            if (window && wp) surface((HDC)wp,r.right,r.bottom,TRUE);
            return 0;
        }
        case WM_PAINT: {
            PAINTSTRUCT paint; HDC dc=BeginPaint(hwnd,&paint); RECT rect; GetClientRect(hwnd,&rect);
            if (!paint_dc) paint_dc=CreateCompatibleDC(dc);
            if (paint_dc && (paint_width!=rect.right || paint_height!=rect.bottom)) {
                if (paint_image) { SelectObject(paint_dc,paint_original); DeleteObject(paint_image); paint_image=NULL; }
                paint_image=CreateCompatibleBitmap(dc,rect.right,rect.bottom);
                if (paint_image) {
                    paint_original=SelectObject(paint_dc,paint_image); paint_width=rect.right; paint_height=rect.bottom;
                }
            }
            surface(paint_image ? paint_dc : dc,rect.right,rect.bottom,TRUE);
            if (paint_image) BitBlt(dc,0,0,rect.right,rect.bottom,paint_dc,0,0,SRCCOPY);
            EndPaint(hwnd,&paint); return 0;
        }
        case WM_DPICHANGED: {
            if (!window) break;
            const RECT *suggested=(RECT *)lp;
            MONITORINFO mi={.cbSize=sizeof(mi)};
            if (!GetMonitorInfoW(MonitorFromRect(suggested,MONITOR_DEFAULTTONEAREST),&mi)) break;
            dpi=layout_dpi(&mi.rcWork,HIWORD(wp)); fonts();
            int width=px(WIDTH),height=px(logical_height());
            SetWindowPos(hwnd,NULL,max(mi.rcWork.left,min(suggested->left,mi.rcWork.right-width)),
                max(mi.rcWork.top,min(suggested->top,mi.rcWork.bottom-height)),width,height,SWP_NOZORDER|SWP_NOACTIVATE);
            layout(); return 0;
        }
        case WM_TIMER:
            if (closing_since) {
                if (wp==EXIT_FADE_TIMER && (!motion_enabled || contrast || exit_fade_finished(hwnd,closing_since))) DestroyWindow(hwnd);
                return 0;
            }
            if (wp==FRAME_TIMER) {
                if (frame_timer) advance_frame(TRUE);
                return 0;
            }
            if (finishing) {
                if (!frame_timer && !submerged_at) advance_frame(FALSE);
                if (submerged_at && !completed) show_completion();
                if (finishing && completed && GetTickCount64()-submerged_at>=1400) end_wash(hwnd);
                return 0;
            }
            if (parent_process && !issue) {
                DWORD wait=WaitForSingleObject(parent_process,0);
                if (wait==WAIT_OBJECT_0) {
                    CloseHandle(parent_process); parent_process=NULL; start_install();
                } else if (wait!=WAIT_FAILED && !parent_ended && GetTickCount64()-waiting_since>20000) {
                    /* It was asked to exit and has had time to save. End it and carry on. */
                    HANDLE end=OpenProcess(PROCESS_TERMINATE,FALSE,parent_pid);
                    if (end) { TerminateProcess(end,1); CloseHandle(end); }
                    parent_ended=TRUE; waiting_since=GetTickCount64();
                } else if (wait==WAIT_FAILED || (parent_ended && GetTickCount64()-waiting_since>15000)) {
                    issue=can_retry=TRUE; SetWindowTextW(install,L"Retry");
                    issue_at(L"Wait for Fish to exit",NULL,ERROR_TIMEOUT);
                    wcscpy(status,L"Windows would not let setup close Fish. No files were changed."); layout();
                }
            }
            if (elevated_process && WaitForSingleObject(elevated_process,0)!=WAIT_TIMEOUT) {
                DWORD result;
                if (!GetExitCodeProcess(elevated_process,&result)) result=GetLastError();
                CloseHandle(elevated_process); elevated_process=NULL;
                issue_at(L"Run elevated setup (worker exit code)",destination,0);
                PostMessageW(hwnd,RESULT,result,0);
            }
            if (busy && demo) {
                pulse++;
                if (pulse<=25) PostMessageW(hwnd,PREPARING,pulse*4,0);
                if (pulse==26) PostMessageW(hwnd,PHASE,1,0);
                if (pulse==45 && !demo_error) PostMessageW(hwnd,PHASE,2,0);
                if (pulse==50) {
                    PostMessageW(hwnd,RESULT,demo_error ? ERROR_INSTALL_FAILURE : ERROR_SUCCESS,0);
                    demo_error=FALSE;
                }
            }
            return 0;
        case PHASE:
            if (!busy || finishing) return 0;
            set_progress(-1);
            wcscpy(status,wp==2 ? L"Checking the installed version\u2026" : wp==3 ? L"Waiting for another installation to finish\u2026"
                : wp==4 ? L"Trying again\u2026" : wp==5 ? L"Closing Fish\u2026"
                : updating ? L"Applying the update\u2026" : L"Installing Fish\u2026");
            SetWindowTextW(description,status); SetWindowTextW(progress_bar,status);
            if (wp<=2) fill_toward(wp==2 ? .92 : .72);
            return 0;
        case RELOCATED:
            SetWindowTextW(folder,destination); return 0;
        case PREPARING:
            if (!busy || finishing) return 0;
            if (progress_value<0 || wp>=100) {
                wcscpy(status,wp>=100 ? L"Verifying files\u2026" : L"Preparing files\u2026");
                SetWindowTextW(description,status); SetWindowTextW(progress_bar,status);
            }
            set_progress(wp>=100 ? -1 : (int)wp);
            fill_toward(.48*unit(wp/100.)); return 0;
        case RESULT:
            if (!busy || finishing || completed) return 0;
            setup_result=(DWORD)wp;
            if (wp==ERROR_SUCCESS || wp==ERROR_SUCCESS_REBOOT_REQUIRED) {
                setup_log(L"Installation finished with code %lu in %ls",(unsigned long)wp,destination);
                begin_wash(SendMessageW(open_app,BM_GETCHECK,0,0)==BST_CHECKED);
                return 0;
            } else {
                busy=FALSE; stop_frames();
                /* Setup has already closed Fish, cleared its folder, waited for Windows Installer and retried. */
                setup_log(L"Setup stopped with code %lu at: %ls; path %ls",(unsigned long)wp,problem_step ? problem_step : L"(no step)",problem_path);
                can_retry=wp==ERROR_CANCELLED || wp==ERROR_ACCESS_DENIED || wp==ERROR_SHARING_VIOLATION || wp==ERROR_LOCK_VIOLATION ||
                    wp==ERROR_INSTALL_SOURCE_ABSENT || wp==ERROR_CRC ||
                    wp==ERROR_INSTALL_ALREADY_RUNNING || wp==ERROR_INSTALL_FAILURE || wp==ERROR_PRODUCT_VERSION ||
                    wp==ERROR_ALREADY_EXISTS || wp==ERROR_TIMEOUT;
                if (wp==ERROR_CANCELLED) wcscpy(status,L"Installation was cancelled. Nothing was changed.");
                else if (wp==ERROR_ACCESS_DENIED) wcscpy(status,L"Windows denied access to a Fish file, and trying again did not help. Details shows which one.");
                else if (wp==ERROR_SHARING_VIOLATION || wp==ERROR_LOCK_VIOLATION) wcscpy(status,L"Another program is holding a Fish file open and would not let go. Details shows which one.");
                else if (wp==ERROR_INSTALL_ALREADY_RUNNING) wcscpy(status,L"Another installation kept Windows Installer busy for five minutes. Retry when it has finished.");
                else if (wp==ERROR_INSTALL_SOURCE_ABSENT) wcscpy(status,L"Windows has lost the installer of the older Fish, and setup could not download it (1612). Check the connection and retry.");
                else if (wp==ERROR_ELEVATION_REQUIRED) wcscpy(status,L"This Fish is installed for all users; updating it needs an administrator.");
                else if (wp==ERROR_BAD_CONFIGURATION) wcscpy(status,L"Windows has conflicting records of where Fish is installed. Details shows what setup found.");
                else if (unsuitable_folder((DWORD)wp)) wcscpy(status,L"Setup could not use this folder or find another place for Fish. Details shows why.");
                else if (wp==ERROR_ALREADY_EXISTS) wcscpy(status,L"An existing Fish shortcut could not be replaced or renamed. Details shows which one.");
                else if (wp==ERROR_TIMEOUT) wcscpy(status,L"Windows Installer did not finish within five minutes.");
                else if (wp==ERROR_CRC) wcscpy(status,L"This copy of setup is damaged, and a complete one could not be downloaded. Check the connection and retry.");
                else if (wp==ERROR_PRODUCT_VERSION) wcscpy(status,L"The installed files did not verify, even after repairing them.");
                else if (wp==ERROR_INSTALL_FAILURE) wcscpy(status,L"Windows Installer stopped (1603) and trying again did not help. Details shows the step.");
                else swprintf(status,512,L"Setup stopped (Windows code %lu). Details shows the step.",(unsigned long)wp);
                if (*quarantine_path) {
                    if (wp!=ERROR_PRODUCT_VERSION) can_retry=FALSE;
                    wcscat(status,L" The previous files were kept.");
                }
                SetWindowTextW(install,L"Retry");
            }
            SetWindowTextW(copy_button,L"Copy details");
            issue=TRUE; layout(); SetFocus(IsWindowVisible(install) ? install : details_button); return 0;
        case WM_COMMAND:
            if (closing_since || HIWORD(wp)!=BN_CLICKED) return 0;
            switch (LOWORD(wp)) {
                case INSTALL:
                    if (busy || finishing || !IsWindowVisible(install)) break;
                    if (completed) {
                        if (finish_launch(reboot ? ERROR_SUCCESS_REBOOT_REQUIRED : ERROR_SUCCESS,updating,TRUE,launch_app))
                            close_coast(hwnd);
                        else SetWindowTextW(description,status);
                    } else if (parent_process) {
                        waiting_since=GetTickCount64(); issue=FALSE;
                        wcscpy(status,L"Waiting for Fish to close\u2026"); layout();
                    } else start_install();
                    break;
                case DETAILS:
                case COPY_DETAILS:
                    if (issue && !busy) {
                        WCHAR details[2000]; details_text(details);
                        if (LOWORD(wp)==COPY_DETAILS && copy_details(hwnd,details))
                            SetWindowTextW(copy_button,L"Copied");
                        else MessageBoxW(hwnd,details,L"Fish setup details",MB_OK|MB_ICONINFORMATION);
                    }
                    break;
                case CANCEL: SendMessageW(hwnd,WM_CLOSE,0,0); break;
                case MINIMIZE: ShowWindow(hwnd,SW_MINIMIZE); break;
                case OPTIONS:
                    if (location_controls()) { expanded=!expanded; layout(); }
                    break;
                case CHANGE: if (location_controls() && expanded && !system_wide_mode) browse(); break;
            }
            return 0;
        case WM_CLOSE: if (finishing && completed) end_wash(hwnd); else if (!busy) close_coast(hwnd); return 0;
        case WM_DESTROY:
            stop_frames(); KillTimer(hwnd,1);
            if (accessible_properties) {
                IAccPropServices_ClearHwndProps(accessible_properties,progress_bar,OBJID_CLIENT,CHILDID_SELF,&PROPID_ACC_VALUE,1);
                IAccPropServices_Release(accessible_properties); accessible_properties=NULL;
            }
            PostQuitMessage(0); return 0;
    }
    return DefWindowProcW(hwnd,message,wp,lp);
}
static BOOL render(const WCHAR *path) {
    dpi=96; fonts(); position();
    int height=logical_height(); DWORD image_bytes=(DWORD)(WIDTH*height*4);
    BITMAPINFO info={0}; info.bmiHeader.biSize=sizeof(BITMAPINFOHEADER); info.bmiHeader.biWidth=WIDTH; info.bmiHeader.biHeight=-height;
    info.bmiHeader.biPlanes=1; info.bmiHeader.biBitCount=32; info.bmiHeader.biCompression=BI_RGB;
    void *pixels=NULL; HDC dc=CreateCompatibleDC(NULL); HBITMAP image=CreateDIBSection(dc,&info,DIB_RGB_COLORS,&pixels,NULL,0);
    if (!image || !pixels) { if (image) DeleteObject(image); DeleteDC(dc); return FALSE; }
    HGDIOBJ old=SelectObject(dc,image); surface(dc,WIDTH,height,TRUE); GdiFlush();
    HANDLE file=CreateFileW(path,GENERIC_WRITE,0,NULL,CREATE_NEW,FILE_ATTRIBUTE_NORMAL,NULL);
    BOOL result=FALSE;
    if (file!=INVALID_HANDLE_VALUE) {
        BITMAPFILEHEADER header={0}; DWORD got=0;
        header.bfType=0x4D42; header.bfOffBits=sizeof(header)+sizeof(BITMAPINFOHEADER); header.bfSize=header.bfOffBits+image_bytes;
        result=WriteFile(file,&header,sizeof(header),&got,NULL) && got==sizeof(header)
            && WriteFile(file,&info.bmiHeader,sizeof(BITMAPINFOHEADER),&got,NULL) && got==sizeof(BITMAPINFOHEADER)
            && WriteFile(file,pixels,image_bytes,&got,NULL) && got==image_bytes;
        CloseHandle(file);
    }
    SelectObject(dc,old); DeleteObject(image); DeleteDC(dc);
    return result;
}
static double luminance(COLORREF color) {
    double values[3]={GetRValue(color)/255.0,GetGValue(color)/255.0,GetBValue(color)/255.0};
    for (int i=0;i<3;i++) values[i]=values[i]<=0.04045 ? values[i]/12.92 : pow((values[i]+0.055)/1.055,2.4);
    return 0.2126*values[0]+0.7152*values[1]+0.0722*values[2];
}
static BOOL status_fits(void) {
    HDC dc=GetDC(description);
    if (!dc) return FALSE;
    RECT room; GetClientRect(description,&room);
    RECT measured=room; WCHAR value[512];
    GetWindowTextW(description,value,ARRAYSIZE(value));
    HGDIOBJ old=SelectObject(dc,body_font);
    DrawTextW(dc,value,-1,&measured,DT_CALCRECT|DT_WORDBREAK|DT_NOPREFIX);
    SelectObject(dc,old); ReleaseDC(description,dc);
    return measured.bottom<=room.bottom && measured.right<=room.right;
}
static BOOL option_test_control(HWND target) {
    HDC dc=CreateCompatibleDC(NULL);
    BITMAPINFO info={0}; info.bmiHeader.biSize=sizeof(BITMAPINFOHEADER);
    info.bmiHeader.biWidth=px(540); info.bmiHeader.biHeight=-px(27); info.bmiHeader.biPlanes=1; info.bmiHeader.biBitCount=32;
    void *pixels=NULL; HBITMAP image=CreateDIBSection(dc,&info,DIB_RGB_COLORS,&pixels,NULL,0);
    if (!dc || !image || !pixels) { if (image) DeleteObject(image); if (dc) DeleteDC(dc); return FALSE; }
    HGDIOBJ previous=SelectObject(dc,image); BOOL valid=TRUE;
    for (int system=0;system<2;system++) {
        colors(system);
        for (int enabled=0;enabled<2;enabled++) for (int checked=0;checked<2;checked++) {
            EnableWindow(target,enabled); SendMessageW(target,BM_SETCHECK,checked ? BST_CHECKED : BST_UNCHECKED,0);
            SendMessageW(target,WM_MOUSEMOVE,0,MAKELPARAM(px(8),px(8)));
            SendMessageW(target,BM_SETSTATE,checked,0);
            unsigned before=option_paints; SendMessageW(target,WM_PRINTCLIENT,(WPARAM)dc,PRF_CLIENT);
            COLORREF foreground=enabled ? text : muted;
            double first=luminance(foreground),second=luminance(background);
            double ratio=(max(first,second)+0.05)/(min(first,second)+0.05);
            int ink=0; RECT client; GetClientRect(target,&client); GdiFlush();
            DWORD rgb=RGB(GetBValue(foreground),GetGValue(foreground),GetRValue(foreground));
            for (int y=0;y<px(27);y++) for (int x=px(25);x<min(px(500),client.right);x++)
                if ((((DWORD *)pixels)[y*px(540)+x]&0xffffff)==rgb) ink++;
            valid=valid && option_paints==before+1 && ratio>=4.5 && ink>25
                && SendMessageW(target,BM_GETCHECK,0,0)==(checked ? BST_CHECKED : BST_UNCHECKED);
        }
    }
    SendMessageW(target,BM_SETSTATE,FALSE,0);
    EnableWindow(target,TRUE); SendMessageW(target,BM_CLICK,0,0);
    valid=valid && SendMessageW(target,BM_GETCHECK,0,0)==BST_UNCHECKED;
    SelectObject(dc,previous); DeleteObject(image); DeleteDC(dc); colors(FALSE); return valid;
}
static BOOL option_test(void) {
    UINT saved=dpi; BOOL valid=TRUE; expanded=TRUE;
    const UINT scales[]={96,120,144,168,192};
    for (unsigned i=0;i<sizeof(scales)/sizeof(scales[0]);i++) {
        dpi=scales[i]; fonts(); position();
        valid=option_test_control(open_app) && status_fits() && valid;
    }
    valid=valid && !system_wide_mode;
    /* A fresh install keeps its buttons in place; only progress-only updates
       remove them. Starting with options open must hide the editable details. */
    busy=TRUE; position();
    WCHAR name[32]; GetWindowTextW(install,name,32);
    valid=valid && logical_height()==HEIGHT && !wcscmp(name,L"Installing\u2026")
        && (GetWindowLongPtrW(options,GWL_STYLE)&WS_VISIBLE) && !IsWindowEnabled(options)
        && (GetWindowLongPtrW(open_app,GWL_STYLE)&WS_VISIBLE) && !IsWindowEnabled(open_app)
        && (GetWindowLongPtrW(install,GWL_STYLE)&WS_VISIBLE) && !IsWindowEnabled(install)
        && !(GetWindowLongPtrW(folder,GWL_STYLE)&WS_VISIBLE) && (GetWindowLongPtrW(progress_bar,GWL_STYLE)&WS_VISIBLE);
    SendMessageW(window,WM_COMMAND,MAKEWPARAM(OPTIONS,BN_CLICKED),(LPARAM)options);
    valid=valid && expanded;
    updating=TRUE; position();
    valid=valid && !(GetWindowLongPtrW(install,GWL_STYLE)&WS_VISIBLE) && !(GetWindowLongPtrW(options,GWL_STYLE)&WS_VISIBLE);
    busy=updating=expanded=FALSE;
    busy=TRUE;
    SendMessageW(window,RESULT,ERROR_DIR_NOT_EMPTY,0);
    valid=valid && issue && (GetWindowLongPtrW(options,GWL_STYLE)&WS_VISIBLE)
        && (GetWindowLongPtrW(details_button,GWL_STYLE)&WS_VISIBLE) && !(GetWindowLongPtrW(install,GWL_STYLE)&WS_VISIBLE) && status_fits();
    SendMessageW(window,WM_COMMAND,MAKEWPARAM(OPTIONS,BN_CLICKED),(LPARAM)options);
    valid=valid && expanded && (GetWindowLongPtrW(change,GWL_STYLE)&WS_VISIBLE);
    select_folder(L"C:\\Example\\Fish");
    valid=valid && !issue && (GetWindowLongPtrW(install,GWL_STYLE)&WS_VISIBLE);
    start_install(); /* Control tests always run in demo mode. */
    valid=valid && busy && !can_retry;
    busy=expanded=FALSE;
    dpi=saved; fonts(); position(); return valid;
}
/* Drive the same UI-thread transition as the timer, without changing system settings. */
static DWORD surf_sample(void) {
    DWORD hash=2166136261U;
    for (int j=px(35);j<px(162);j+=2) for (int i=px(185);i<px(669);i+=2)
        hash=(hash^art_bits[(size_t)j*art_w+i])*16777619U;
    return hash;
}
static BOOL motion_test(void) {
    motion=(FillMotion){0}; shore_phase=0;
    updating=busy=TRUE; issue=completed=finishing=reboot=FALSE; reset_art(); position();
    if (!ensure_art(px(WIDTH),px(logical_height())) || !coast) return FALSE;
    DWORD *nose=art_bits+(size_t)px(104)*art_w+px(379),*tail=art_bits+(size_t)px(62)*art_w+px(658);
    compose_shore(1,0); DWORD filled=*nose;
    compose_shore(0,0); DWORD base=*nose,thin_tail=*tail;
    compose_shore(.33,0); BOOL swells=*tail==thin_tail && *nose!=base;
    BOOL blended=FALSE;
    BOOL valid=contrast || (base!=filled && swells);
    compose_shore(.92,0);
    valid=valid && shore_edges[px(64)]<WIDTH;
    compose_shore(1,0);
    for (int y=0;y<art_h;y++) valid=valid && shore_edges[y]>WIDTH+12;
    FillMotion m={.goal=.48,.last=1000};
    for (unsigned tick=1;valid && tick<=250;tick++) {
        double before=m.shown;
        if (tick==20) m.goal=.72;
        motion_step(&m,1000+tick*16,TRUE);
        valid=m.shown>=before && m.shown<=m.goal && m.shown<1 && (tick!=1 || (m.shown>0 && m.shown<m.goal));
        if (tick<=20) {
            compose_shore(m.shown,0);
            if (*nose!=base && *nose!=filled) blended=TRUE;
        }
    }
    if (!valid || (!contrast && !blended)) fprintf(stderr,"Tide sweep failed: dpi=%u contrast=%d tip=%06lx/%06lx tail=%06lx/%06lx blended=%d swells=%d\n",
        dpi,contrast,base,filled,thin_tail,*tail,blended,swells);
    valid=valid && m.shown==m.goal && (contrast || blended);
    /* With identical progress, the caustics move but the dry sand stays put. */
    DWORD *shell=art_bits+(size_t)px(61)*art_w+px(650);
    compose_shore(m.shown,0);
    DWORD foam=surf_sample(),still_shell=*shell;
    shore_phase=1.56; compose_shore(m.shown,shore_phase);
    if (!contrast && surf_sample()==foam) fputs("Tide did not move between phases.\n",stderr);
    if (*shell!=still_shell) fputs("Dry sand moved.\n",stderr);
    valid=valid && (contrast || surf_sample()!=foam) && *shell==still_shell;
    motion=m; apply_motion_preference(FALSE);
    /* A reduced-motion ribbon also drops its travelling ripple. Compare two
       fully static frames rather than a static frame against animated ink. */
    DWORD reduced=surf_sample();
    advance_frame(FALSE);
    valid=valid && surf_sample()==reduced && !frame_timer && shore_phase==0;
    motion=(FillMotion){0}; SendMessageW(window,PREPARING,47,0);
    valid=valid && !frame_timer && motion.shown==motion.goal && motion.shown<=.47 && SendMessageW(progress_bar,PBM_GETPOS,0,0)==47;
    SendMessageW(window,PHASE,2,0);
    fill_toward(.48); /* A late/duplicate report must never pull the fill backwards. */
    valid=valid && motion.shown==.92 && frame_fill==motion.shown && (GetWindowLongPtrW(progress_bar,GWL_STYLE)&PBS_MARQUEE);
    wcscpy(status,L"Checking the installed version\u2026");
    SendMessageW(window,RESULT,ERROR_SUCCESS_REBOOT_REQUIRED,0);
    valid=valid && busy && finishing && !completed && !reboot && motion.shown==1 && frame_fill==1 &&
        !wcscmp(status,L"Checking the installed version\u2026");
    SendMessageW(window,WM_TIMER,1,0);
    valid=valid && !busy && completed && reboot && !finishing && !wcsncmp(status,L"Installed.",10) && status_fits();
    busy=TRUE; issue=completed=reboot=FALSE; motion.shown=motion.goal=.72;
    SendMessageW(window,RESULT,ERROR_INSTALL_FAILURE,0);
    valid=valid && !busy && issue && !finishing && !completed && motion.shown==.72 && status_fits();
    return valid;
}
#include "fish-setup-unattended.h"
int WINAPI wWinMain(HINSTANCE instance,HINSTANCE previous,PWSTR command,int show) {
    (void)previous; (void)command;
    int count=0; LPWSTR *args=CommandLineToArgvW(GetCommandLineW(),&count);
    if (!args) return 2;
    Request request; BOOL requested=FALSE;
    ZeroMemory(&request,sizeof(request));
    if (count==3 && !wcscmp(args[1],L"--check-image")) {
        BOOL valid=startup_intact(args[2]); LocalFree(args); return valid ? 0 : ERROR_INVALID_DATA;
    }
    if (count==2 && !wcscmp(args[1],L"--self-test")) {
        WCHAR quote[100]=L"";
        BOOL valid=fish_quote(quote,100,L"C:\\path with space\\") && !wcscmp(quote,L"\"C:\\path with space\\\\\"");
        valid=valid && !fish_quote(quote,4,L"too long") && location_test() && completion_test(); LocalFree(args); return valid ? 0 : 1;
    }
    if (count==2 && !wcscmp(args[1],L"--verify-payload")) {
        WCHAR self[32768]; GetModuleFileNameW(NULL,self,32768);
        HANDLE file=CreateFileW(self,GENERIC_READ,FILE_SHARE_READ,NULL,OPEN_EXISTING,FILE_ATTRIBUTE_NORMAL,NULL);
        Footer footer; ULONGLONG offset; BOOL valid=file!=INVALID_HANDLE_VALUE && payload(file,&footer,&offset);
        if (file!=INVALID_HANDLE_VALUE) CloseHandle(file); LocalFree(args); return valid ? 0 : 1;
    }
    if (count==5 && !wcscmp(args[1],L"--fetch-original")) {
        /* Fetches and checks a published installer exactly as a repair would, into a folder of the caller's. */
        WCHAR msi[MAX_PATH]; HANDLE hold=INVALID_HANDLE_VALUE;
        CoInitializeEx(NULL,COINIT_APARTMENTTHREADED);
        DWORD fetched=cache_directory(args[4]);
        if (!fetched) fetched=fetch_original(args[3],args[2],args[4],msi,&hold);
        if (hold!=INVALID_HANDLE_VALUE) CloseHandle(hold);
        CoUninitialize(); LocalFree(args); return (int)fetched;
    }
    BOOL preview=count>=3 && count<=5 && !wcscmp(args[1],L"--render-preview");
    BOOL controls=count==2 && !wcscmp(args[1],L"--test-controls");
    BOOL interactive=count>=2 && count<=3 && (!wcscmp(args[1],L"--preview-installer") ||
        !wcscmp(args[1],L"--preview-update") || !wcscmp(args[1],L"--preview-update-error") || !wcscmp(args[1],L"--preview-launch-error"));
#ifdef FISH_PREVIEW_ONLY
    if (count==1) interactive=TRUE;
    if (!interactive && !preview && !controls) { LocalFree(args); return 2; }
#endif
    WCHAR preview_path[32768]=L"";
    if (preview || interactive || controls) {
        demo=TRUE;
        const WCHAR *theme=preview && count==5 ? args[4] : interactive && count==3 ? args[2] : NULL;
        if (theme) {
            theme_override=coast_theme_name(theme);
            if (theme_override==COAST_AUTO) { LocalFree(args); return 2; }
        }
        if (preview) {
            if (wcslen(args[2])>=32768) { LocalFree(args); return 2; } wcscpy(preview_path,args[2]);
            if (count>=4) {
                if (!wcscmp(args[3],L"update")) { updating=TRUE; busy=TRUE; motion.shown=motion.goal=.72; wcscpy(status,L"Applying the update\u2026"); }
                else if (!wcscmp(args[3],L"update-start")) { updating=TRUE; busy=TRUE; progress_value=0; wcscpy(status,L"Verifying the installer\u2026"); }
                else if (!wcscmp(args[3],L"options")) expanded=TRUE;
                else if (wcscmp(args[3],L"installer")) { LocalFree(args); return 2; }
            }
        } else if (interactive) {
            updating=count>1 && wcscmp(args[1],L"--preview-installer")!=0;
            demo_error=count>1 && !wcscmp(args[1],L"--preview-update-error");
            demo_launch_error=count>1 && !wcscmp(args[1],L"--preview-launch-error");
        }
    }
    if (count==5 && !wcscmp(args[1],L"--update-pid") && !wcscmp(args[3],L"--data-dir")) {
        WCHAR *end=NULL; unsigned long pid=wcstoul(args[2],&end,10);
        if (!pid || *end || !*args[4] || wcslen(args[4])>=32700) { LocalFree(args); return 2; }
        parent_pid=(DWORD)pid; wcscpy(data_directory,args[4]); updating=TRUE;
    } else if ((count==3 || count==4) && !wcscmp(args[1],L"--elevated-all-users")) {
        if (!*args[2] || wcslen(args[2])>=32700) { LocalFree(args); return 2; }
        wcscpy(destination,args[2]);
        system_wide_mode=TRUE; elevated_autostart=TRUE;
        if (count==4) {
            if (!wcscmp(args[3],L"--worker")) {
                LocalFree(args); normalize_destination();
                if (!IsUserAnAdmin()) return ERROR_ELEVATION_REQUIRED;
                open_log(NULL,TRUE,TRUE);
                setup_log(L"Fish " FISH_VERSION L" setup: the administrator part started for %ls",destination);
                DWORD worked=install_resolved(run_msi);
                log_outcome(L"The administrator part",worked);
                return (int)worked;
            }
            if (!wcscmp(args[3],L"--open-app")) elevated_open_app=TRUE;
            else if (!wcscmp(args[3],L"--no-open-app")) elevated_open_app=FALSE;
            else { LocalFree(args); return 2; }
        }
    } else if (count!=1 && !demo) {
        parse_request(count,args,&request);
        requested=!request.invalid;
        if (!requested) {
            BOOL silent=FALSE;
            for (int i=1;i<count;i++) silent=silent || switch_named(args[i],L"quiet") || switch_named(args[i],L"q")
                || switch_named(args[i],L"silent") || switch_named(args[i],L"s");
            if (!silent) MessageBoxW(NULL,usage_text,L"Fish setup",MB_OK|MB_ICONWARNING);
            LocalFree(args); return ERROR_INVALID_COMMAND_LINE;
        }
    }
    LocalFree(args); CoInitializeEx(NULL,COINIT_APARTMENTTHREADED);
    if (requested && (request.quiet || request.plan || request.uninstall || request.help)) {
        int outcome=unattended(&request);
        if (log_file!=INVALID_HANDLE_VALUE) CloseHandle(log_file);
        CoUninitialize(); return outcome;
    }
    if (!demo) {
        installed_location();
        if (requested) {
            DWORD refused=apply_request(&request);
            if (refused) { if (log_file!=INVALID_HANDLE_VALUE) CloseHandle(log_file); CoUninitialize(); return (int)refused; }
            if (new_machine_install) wcscpy(status,L"Ready to install for all users of this computer.");
        } else {
            open_log(NULL,system_wide_mode && IsUserAnAdmin(),FALSE);
            setup_log(L"Fish " FISH_VERSION L" setup started as %ls%ls; %ls in %ls",account_kind(),updating ? L" to update Fish" : L"",
                registered_installation ? (system_wide_mode ? L"Fish is installed for all users" : L"Fish is installed for this account")
                    : L"no Fish is on record, standard folder",destination);
        }
    } else {
        wcscpy(user_default_dest,L"%LOCALAPPDATA%\\Fish");
        wcscpy(destination,user_default_dest);
    }
    if (!*destination) { fatal=issue=TRUE; wcscpy(status,L"Setup could not resolve a safe installation folder. No files were changed."); }
    INITCOMMONCONTROLSEX init={sizeof(init),ICC_PROGRESS_CLASS|ICC_STANDARD_CLASSES}; InitCommonControlsEx(&init);
    WNDCLASSEXW klass={0}; klass.cbSize=sizeof(klass); klass.lpfnWndProc=procedure; klass.hInstance=instance;
    klass.lpszClassName=L"FishSetup"; klass.hCursor=LoadCursorW(NULL,IDC_ARROW);
    klass.hIcon=LoadImageW(instance,MAKEINTRESOURCEW(1),IMAGE_ICON,32,32,LR_SHARED);
    klass.hIconSm=LoadImageW(instance,MAKEINTRESOURCEW(1),IMAGE_ICON,16,16,LR_SHARED);
    RegisterClassExW(&klass); colors(FALSE);
    DWORD style=WS_POPUP|WS_SYSMENU|WS_MINIMIZEBOX;
    POINT launch_point={0,0}; GetCursorPos(&launch_point);
    HMONITOR monitor=MonitorFromPoint(launch_point,MONITOR_DEFAULTTONEAREST);
    HWND foreground=GetForegroundWindow(); DWORD owner_pid=0;
    if (foreground && updating && parent_pid && GetWindowThreadProcessId(foreground,&owner_pid) && owner_pid==parent_pid)
        monitor=MonitorFromWindow(foreground,MONITOR_DEFAULTTONEAREST);
    MONITORINFO launch={.cbSize=sizeof(launch)};
    if (!GetMonitorInfoW(monitor,&launch)) { CoUninitialize(); return 4; }
    RECT work=launch.rcWork;
    /* A hidden HWND on the launch display gives us its effective DPI before we
       center or show anything. No 96-DPI primary-screen rectangle to correct. */
    /* Present the animation and native child controls together, not a cleared
       child background followed by text/checkmarks in a second visible paint. */
    window=CreateWindowExW(WS_EX_APPWINDOW|WS_EX_COMPOSITED,klass.lpszClassName,updating ? L"Updating Fish" : L"Install Fish",
        style,work.left+(work.right-work.left)/2,work.top+(work.bottom-work.top)/2,1,1,NULL,NULL,instance,NULL);
    if (!window) { DeleteObject(field_brush); CoUninitialize(); return 4; }
    dpi=layout_dpi(&work,GetDpiForWindow(window)); fonts();
    int start_w=px(WIDTH),start_h=px(logical_height());
    SetWindowPos(window,NULL,work.left+(work.right-work.left-start_w)/2,work.top+(work.bottom-work.top-start_h)/2,
        start_w,start_h,SWP_NOZORDER|SWP_NOACTIVATE);
    DwmSetWindowAttribute(window,20,&dark_theme,sizeof(dark_theme));
    DWORD corner=2; DwmSetWindowAttribute(window,33,&corner,sizeof(corner));
    CoCreateInstance(&CLSID_AccPropServices,NULL,CLSCTX_INPROC_SERVER,&IID_IAccPropServices,(void **)&accessible_properties);
    motion_preference(); set_progress(progress_value); layout();
    if (preview || controls) {
        BOOL valid=controls ? option_test() : render(preview_path);
        if (controls && !valid) fputs("Setup option geometry or state failed.\n",stderr);
        if (controls) for (int mode=0;mode<3;mode++) for (UINT scale=96;scale<=144;scale+=48) {
            theme_override=mode==1 ? COAST_DARK : COAST_LIGHT;
            dpi=scale; colors(mode==2); fonts();
            BOOL pass=motion_test();
            if (!pass) fprintf(stderr,"Setup motion check failed: appearance %d at %u DPI.\n",mode,scale);
            valid=pass && valid;
        }
        DestroyWindow(window);
        if (field_brush) DeleteObject(field_brush);
        reset_art(); DeleteObject(body_font); DeleteObject(title_font); DeleteObject(medium_font);
        CoUninitialize(); return valid ? 0 : 1;
    }
    if (updating && !demo && !fatal) {
        parent_process=OpenProcess(SYNCHRONIZE|PROCESS_QUERY_LIMITED_INFORMATION,FALSE,parent_pid);
        if (parent_process) {
            WCHAR path[32768]; DWORD size=32768;
            if (!QueryFullProcessImageNameW(parent_process,0,path,&size) || !*path) {
                fatal=TRUE;
            }
            else {
                const WCHAR *name=wcsrchr(path,L'\\');
                if (!name || _wcsicmp(name+1,L"Fish.exe")) fatal=TRUE;
            }
        } else if (GetLastError()!=ERROR_INVALID_PARAMETER) fatal=TRUE;
        waiting_since=GetTickCount64();
        if (fatal) { issue=TRUE; wcscpy(status,L"Fish's process identity could not be checked. No update was installed."); }
        else wcscpy(status,L"Waiting for Fish to close\u2026");
        layout();
    }
    if (updating && demo) { wcscpy(status,L"Verifying the installer\u2026"); layout(); }
    ShowWindow(window,show); UpdateWindow(window);
    if (elevated_autostart || (updating && !parent_process && !fatal)) start_install();
    if (!compact_view()) SetFocus(install);
    MSG message;
    while (GetMessageW(&message,NULL,0,0)>0) {
        if (message.message==WM_KEYDOWN && message.wParam==VK_RETURN) {
            HWND focused=GetFocus();
            if (focused && IsWindowVisible(focused) && IsWindowEnabled(focused) &&
                (focused==cancel || focused==change || focused==open_app || focused==install || focused==options || focused==minimize || focused==details_button))
                SendMessageW(focused,BM_CLICK,0,0);
            continue;
        }
        if (message.message==WM_KEYDOWN && message.wParam==VK_ESCAPE && !busy) { SendMessageW(window,WM_CLOSE,0,0); continue; }
        if (!IsDialogMessageW(window,&message)) { TranslateMessage(&message); DispatchMessageW(&message); }
    }
    if (parent_process) CloseHandle(parent_process);
    if (paint_image) { SelectObject(paint_dc,paint_original); DeleteObject(paint_image); }
    if (paint_dc) DeleteDC(paint_dc);
    reset_art(); DeleteObject(body_font); DeleteObject(title_font); DeleteObject(medium_font); DeleteObject(field_brush); CoUninitialize();
    /* The window was closed: finished, finished pending a restart, stopped at a step, or never started. */
    int outcome=demo ? 0 : completed ? (reboot ? ERROR_SUCCESS_REBOOT_REQUIRED : ERROR_SUCCESS) : setup_result ? (int)setup_result : ERROR_INSTALL_USEREXIT;
    setup_log(L"Setup closed with exit code %d",outcome);
    if (log_file!=INVALID_HANDLE_VALUE) CloseHandle(log_file);
    return outcome;
}
