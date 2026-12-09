/* Setup's own record of what it did, kept for whoever has to work out later why an installation went the
   way it did. It holds steps, paths and Windows result codes, and nothing Fish itself was showing. */
#include <stdarg.h>
static HANDLE log_file=INVALID_HANDLE_VALUE;
static WCHAR log_path[MAX_PATH],msi_log_path[MAX_PATH];
/* /quiet: no window and no questions. /offline: never download. A machine-wide installation may be started
   from nothing only when an administrator asked for it. */
static BOOL quiet_mode=FALSE,offline_mode=FALSE,new_machine_install=FALSE;
/* The standard folder of an installation for all users, once an administrator has asked for one there. */
static WCHAR machine_default_dest[MAX_PATH];

static void setup_log(const WCHAR *format,...) {
    if (log_file==INVALID_HANDLE_VALUE) return;
    WCHAR line[2400]; SYSTEMTIME now; GetLocalTime(&now);
    int head=swprintf(line,32,L"%04u-%02u-%02u %02u:%02u:%02u.%03u ",now.wYear,now.wMonth,now.wDay,
        now.wHour,now.wMinute,now.wSecond,now.wMilliseconds);
    va_list arguments; va_start(arguments,format);
    int body=vswprintf(line+head,2300,format,arguments);
    va_end(arguments);
    if (body<0) { line[head+2299]=0; body=(int)wcslen(line+head); }
    wcscpy(line+head+body,L"\r\n");
    char bytes[7300]; DWORD wrote;
    int count=WideCharToMultiByte(CP_UTF8,0,line,head+body+2,bytes,sizeof(bytes),NULL,NULL);
    /* The file is opened for appending only, so a line from the elevated half lands whole beside this one's. */
    if (count>0) WriteFile(log_file,bytes,(DWORD)count,&wrote,NULL);
}
static BOOL system_account(void) {
    HANDLE token; BYTE buffer[128]; DWORD size=sizeof(buffer); BOOL result=FALSE;
    if (!OpenProcessToken(GetCurrentProcess(),TOKEN_QUERY,&token)) return FALSE;
    if (GetTokenInformation(token,TokenUser,buffer,size,&size)) result=IsWellKnownSid(((TOKEN_USER *)buffer)->User.Sid,WinLocalSystemSid);
    CloseHandle(token); return result;
}
/* The standard place is the account's own temporary folder. A run with administrator rights for every account
   writes under the Windows folder instead, where no other account can put a link in its way. `append` joins a
   log another part of the same installation has already started. */
static void open_log(const WCHAR *requested,BOOL machine,BOOL append) {
    WCHAR folder[MAX_PATH]=L"",previous[MAX_PATH];
    if (log_file!=INVALID_HANDLE_VALUE) return;
    if (requested && *requested) {
        DWORD length=GetFullPathNameW(requested,MAX_PATH-16,log_path,NULL);
        if (!length || length>=MAX_PATH-16) { *log_path=0; return; }
    } else {
        if (machine) {
            UINT length=GetWindowsDirectoryW(folder,MAX_PATH);
            if (!length || length>MAX_PATH-40) return;
            wcscat(folder,L"\\Logs"); CreateDirectoryW(folder,NULL);
            wcscat(folder,L"\\Fish"); CreateDirectoryW(folder,NULL);
        } else {
            DWORD length=GetTempPathW(MAX_PATH,folder);
            if (!length || length>MAX_PATH-40) return;
            folder[length-1]=0;
        }
        swprintf(log_path,MAX_PATH,L"%ls\\Fish-setup.log",folder);
    }
    size_t stem=wcslen(log_path);
    if (stem>4 && !_wcsicmp(log_path+stem-4,L".log")) stem-=4;
    swprintf(msi_log_path,MAX_PATH,L"%.*ls-msi.log",(int)stem,log_path);
    swprintf(previous,MAX_PATH,L"%.*ls.previous.log",(int)stem,log_path);
    if (!append) {
        MoveFileExW(log_path,previous,MOVEFILE_REPLACE_EXISTING);
        DeleteFileW(msi_log_path);
    }
    log_file=CreateFileW(log_path,FILE_APPEND_DATA,FILE_SHARE_READ|FILE_SHARE_WRITE,NULL,append ? OPEN_ALWAYS : CREATE_NEW,
        FILE_ATTRIBUTE_NORMAL|FILE_FLAG_OPEN_REPARSE_POINT,NULL);
    BY_HANDLE_FILE_INFORMATION info;
    if (log_file!=INVALID_HANDLE_VALUE && (!GetFileInformationByHandle(log_file,&info)
            || (info.dwFileAttributes&(FILE_ATTRIBUTE_DIRECTORY|FILE_ATTRIBUTE_REPARSE_POINT)) || info.nNumberOfLinks!=1)) {
        CloseHandle(log_file); log_file=INVALID_HANDLE_VALUE;
    }
    if (log_file==INVALID_HANDLE_VALUE) *log_path=*msi_log_path=0;
}
static void append_msi_log(WCHAR *command,size_t capacity) {
    if (!*msi_log_path || wcslen(command)+wcslen(msi_log_path)+16>=capacity) return;
    wcscat(command,L" /L*v+ ");
    fish_quote(command,capacity,msi_log_path);
}
