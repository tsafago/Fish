/* Only Windows Installer removes installed components. Setup owns immutable
   source files outside INSTALLDIR, so rollback and future maintenance can read them. */
static void issue_at(const WCHAR *step,const WCHAR *path,DWORD code) {
    problem_step=step; problem_code=code;
    wcsncpy(problem_path,path ? path : L"",MAX_PATH-1); problem_path[MAX_PATH-1]=0;
    for (WCHAR *p=problem_path;*p;p++) if (*p<32 || (*p>=0x202a && *p<=0x202e) || (*p>=0x2066 && *p<=0x2069)) *p=L'?';
}

#define RELEASED_PRODUCT L"{E39FAF6D-619A-403C-8F4D-2CF1644A5EC6}"
static const Footer released_msi={"",61710948,{0x37,0x76,0x64,0x50,0xa9,0x17,0xa6,0x65,0x11,0x7b,0x5c,0xa6,0xc6,0x1e,0x17,0xc6,
    0x10,0xcd,0xd6,0x6d,0xe7,0x42,0xf1,0xd9,0xed,0xef,0xe1,0x1e,0x15,0xda,0xef,0xdf}};

static DWORD local_path_error(const WCHAR *path) {
    WCHAR copy[MAX_PATH],canonical[MAX_PATH];
    if (wcslen(path)>=MAX_PATH || wcslen(path)<4 || path[1]!=L':' || path[2]!=L'\\'
            || wcspbrk(path+3,L":/\"*?") || GetFullPathNameW(path,MAX_PATH,canonical,NULL)!=wcslen(path)
            || _wcsicmp(canonical,path)) return ERROR_BAD_PATHNAME;
    for (const WCHAR *p=path;*p;p++)
        if (*p<32 || (*p>=0x202a && *p<=0x202e) || (*p>=0x2066 && *p<=0x2069)) return ERROR_BAD_PATHNAME;
    WCHAR volume[]={path[0],L':',L'\\',0};
    if (GetDriveTypeW(volume)!=DRIVE_FIXED) return ERROR_BAD_PATHNAME;
    wcscpy(copy,path);
    for (WCHAR *p=copy+3;;p++) {
        if (*p!=L'\\' && *p) continue;
        if (p==copy+3 || p[-1]==L'.' || p[-1]==L' ' || p[-1]==L'\\') return ERROR_BAD_PATHNAME;
        WCHAR end=*p; *p=0; DWORD attr=GetFileAttributesW(copy),error=GetLastError(); *p=end;
        if (attr==INVALID_FILE_ATTRIBUTES) {
            if (error!=ERROR_FILE_NOT_FOUND && error!=ERROR_PATH_NOT_FOUND) return error;
        } else if (attr&FILE_ATTRIBUTE_REPARSE_POINT) return ERROR_REPARSE_POINT_ENCOUNTERED;
        if (!end) break;
    }
    return ERROR_SUCCESS;
}
static BOOL safe_local_path(const WCHAR *path) { return local_path_error(path)==ERROR_SUCCESS; }
static DWORD cache_directory(const WCHAR *path) {
    DWORD error=local_path_error(path);
    if (error) return error;
    if (!CreateDirectoryW(path,NULL) && GetLastError()!=ERROR_ALREADY_EXISTS) return GetLastError();
    DWORD a=GetFileAttributesW(path);
    if (a==INVALID_FILE_ATTRIBUTES) return GetLastError();
    return (a&(FILE_ATTRIBUTE_DIRECTORY|FILE_ATTRIBUTE_REPARSE_POINT))==FILE_ATTRIBUTE_DIRECTORY ? ERROR_SUCCESS : ERROR_DIRECTORY;
}
static BOOL unique_child(const WCHAR *root,const WCHAR *stem,WCHAR result[MAX_PATH]) {
    GUID id; WCHAR guid[39];
    if (wcslen(root)+wcslen(stem)+38>=MAX_PATH || FAILED(CoCreateGuid(&id))) return FALSE;
    StringFromGUID2(&id,guid,39);
    swprintf(result,MAX_PATH,L"%ls%ls%ls",root,stem,guid);
    return TRUE;
}
static HANDLE open_source(const WCHAR *path,const Footer *identity) {
    HANDLE f=CreateFileW(path,GENERIC_READ,FILE_SHARE_READ,NULL,OPEN_EXISTING,
        FILE_FLAG_OPEN_REPARSE_POINT|FILE_FLAG_SEQUENTIAL_SCAN,NULL);
    if (f!=INVALID_HANDLE_VALUE) {
        LARGE_INTEGER size; BY_HANDLE_FILE_INFORMATION info; BYTE digest[32];
        if (GetFileInformationByHandle(f,&info) && !(info.dwFileAttributes&(FILE_ATTRIBUTE_DIRECTORY|FILE_ATTRIBUTE_REPARSE_POINT))
                && GetFileSizeEx(f,&size) && (ULONGLONG)size.QuadPart==identity->length
                && fish_hash(f,0,identity->length,digest) && !memcmp(identity->hash,digest,32)) return f;
        CloseHandle(f);
    }
    return INVALID_HANDLE_VALUE;
}
static DWORD write_source(HANDLE self,ULONGLONG offset,const Footer *identity,HANDLE tmp) {
    LARGE_INTEGER pos; pos.QuadPart=offset;
    if (!SetFilePointerEx(self,pos,NULL,FILE_BEGIN)) return GetLastError();
    ULONGLONG left=identity->length; BYTE buffer[65536],actual[32]; int last=-1;
    while (left) {
        DWORD got,wrote,want=(DWORD)min(left,sizeof(buffer));
        if (!ReadFile(self,buffer,want,&got,NULL)) return GetLastError();
        if (!got) return ERROR_CRC;
        if (!WriteFile(tmp,buffer,got,&wrote,NULL)) return GetLastError();
        if (wrote!=got) return ERROR_WRITE_FAULT;
        left-=got; int percent=(int)((identity->length-left)*100/identity->length);
        if (window && percent!=last) PostMessageW(window,PREPARING,percent,0);
        last=percent;
    }
    if (!FlushFileBuffers(tmp)) return GetLastError();
    return fish_hash(tmp,0,identity->length,actual) && !memcmp(actual,identity->hash,32) ? ERROR_SUCCESS : ERROR_CRC;
}
static DWORD stage_source(HANDLE self,ULONGLONG offset,const Footer *identity,const WCHAR *base,const WCHAR *name,
        WCHAR path[MAX_PATH],HANDLE *hold) {
    const WCHAR *step=L"Stage the verified MSI";
    WCHAR dir[MAX_PATH],partial[MAX_PATH],hex[65]; BOOL private_slot=FALSE;
    issue_at(step,base,0);
    if (wcslen(base)+100>=MAX_PATH) return ERROR_FILENAME_EXCED_RANGE;
    DWORD err=cache_directory(base);
    if (err) return err;
    for (int i=0;i<32;i++) swprintf(hex+i*2,3,L"%02x",identity->hash[i]);
    swprintf(dir,MAX_PATH,L"%ls\\%ls",base,hex);
    issue_at(step,dir,0);
    if ((err=cache_directory(dir))) return err;
    swprintf(path,MAX_PATH,L"%ls\\%ls",dir,name);
    issue_at(step,path,0);
    if ((err=local_path_error(path))) return err;
    *hold=open_source(path,identity);
    if (*hold!=INVALID_HANDLE_VALUE) return ERROR_SUCCESS;
    DWORD attr=GetFileAttributesW(path);
    if (attr!=INVALID_FILE_ATTRIBUTES) {
        /* A damaged or blocked source might still be in use. Stage beside it,
           without removing it or changing the MSI's canonical filename. */
        WCHAR aside[MAX_PATH];
        if (!unique_child(base,L"\\source-",aside) || wcslen(aside)+wcslen(name)+1>=MAX_PATH) return ERROR_FILENAME_EXCED_RANGE;
        issue_at(step,aside,0);
        if (!CreateDirectoryW(aside,NULL)) return GetLastError();
        wcscpy(dir,aside); private_slot=TRUE;
        swprintf(path,MAX_PATH,L"%ls\\%ls",dir,name);
    } else {
        err=GetLastError();
        if (err!=ERROR_FILE_NOT_FOUND && err!=ERROR_PATH_NOT_FOUND) return err;
    }
    if (!unique_child(dir,L"\\writing-",partial)) err=ERROR_FILENAME_EXCED_RANGE;
    else {
        issue_at(step,partial,0);
        HANDLE tmp=CreateFileW(partial,GENERIC_WRITE|GENERIC_READ,0,NULL,CREATE_NEW,
                FILE_FLAG_OPEN_REPARSE_POINT|FILE_FLAG_SEQUENTIAL_SCAN,NULL);
        if (tmp==INVALID_HANDLE_VALUE) err=GetLastError();
        else {
            err=write_source(self,offset,identity,tmp);
            CloseHandle(tmp);
            if (!err) {
                issue_at(step,path,0);
                if (MoveFileExW(partial,path,MOVEFILE_WRITE_THROUGH)) {
                    *hold=open_source(path,identity);
                    if (*hold==INVALID_HANDLE_VALUE) err=ERROR_CRC;
                } else {
                    err=GetLastError();
                    if (err==ERROR_ALREADY_EXISTS || err==ERROR_FILE_EXISTS) {
                        *hold=open_source(path,identity);
                        if (*hold!=INVALID_HANDLE_VALUE) err=ERROR_SUCCESS;
                    }
                    DeleteFileW(partial);
                }
            } else DeleteFileW(partial);
        }
    }
    if (err && private_slot) RemoveDirectoryW(dir);
    return err;
}

#define LEGACY_REMOVE_ROOT L"RM_RF48431AECBD69377EA800D62616352F20"
static void legacy_root_key(WCHAR key[64],const WCHAR *version) {
    swprintf(key,64,L"Software\\Fish\\Fish\\%ls",version);
}
/* A stale RemoveFolderEx root must not let MSI walk outside the inspected tree. */
static BOOL legacy_root_matches(const WCHAR *dest,const WCHAR *version) {
    const HKEY hives[]={HKEY_CURRENT_USER,HKEY_LOCAL_MACHINE};
    WCHAR key[64]; legacy_root_key(key,version);
    for (unsigned i=0;i<2;i++) {
        WCHAR stored[MAX_PATH]; DWORD bytes=sizeof(stored);
        LONG result=RegGetValueW(hives[i],key,LEGACY_REMOVE_ROOT,
                RRF_RT_REG_SZ|RRF_SUBKEY_WOW6464KEY,NULL,stored,&bytes);
        if (result==ERROR_FILE_NOT_FOUND || result==ERROR_PATH_NOT_FOUND) continue;
        if (result!=ERROR_SUCCESS) return FALSE;
        trim_trailing_slash(stored);
        if (_wcsicmp(stored,dest)) return FALSE;
    }
    return TRUE;
}
#include "fish-setup-inventory.h"

enum EntryKind { UNKNOWN_ENTRY, FILE_ENTRY, DIRECTORY_ENTRY };
static enum EntryKind image_entry(const WCHAR *relative) {
    for (unsigned i=0;image_entries[i].path;i++)
        if (!_wcsicmp(relative,image_entries[i].path)) return image_entries[i].directory ? DIRECTORY_ENTRY : FILE_ENTRY;
    return UNKNOWN_ENTRY;
}
/* Older jpackage MSIs recursively removed the install directory. Refuse an
   upgrade if it could remove files outside the packaged inventory. */
enum ImageOwner { FRESH, LEGACY, CURRENT, QUARANTINE };
static DWORD replaceable_file(const WCHAR *path) {
    HANDLE f=CreateFileW(path,DELETE|FILE_READ_ATTRIBUTES,FILE_SHARE_READ|FILE_SHARE_WRITE|FILE_SHARE_DELETE,
            NULL,OPEN_EXISTING,FILE_FLAG_OPEN_REPARSE_POINT,NULL);
    if (f==INVALID_HANDLE_VALUE) return GetLastError();
    BY_HANDLE_FILE_INFORMATION info;
    DWORD error=!GetFileInformationByHandle(f,&info) ? GetLastError()
        : info.dwFileAttributes&FILE_ATTRIBUTE_REPARSE_POINT ? ERROR_REPARSE_POINT_ENCOUNTERED
        : info.nNumberOfLinks!=1 ? ERROR_TOO_MANY_LINKS : ERROR_SUCCESS;
    CloseHandle(f);
    return error;
}
static BOOL directory_owned(WCHAR path[32768],size_t base,enum ImageOwner owner,PriorImage *prior) {
    size_t len=wcslen(path);
    if (len>=MAX_PATH-4) { issue_at(L"Read installation folder",path,ERROR_FILENAME_EXCED_RANGE); return FALSE; }
    wcscat(path,L"\\*");
    WIN32_FIND_DATAW entry; HANDLE h=FindFirstFileW(path,&entry);
    path[len]=0;
    if (h==INVALID_HANDLE_VALUE) {
        DWORD err=GetLastError();
        if (err==ERROR_FILE_NOT_FOUND || err==ERROR_PATH_NOT_FOUND) return TRUE;
        issue_at(L"Read installation folder",path,err); return FALSE;
    }
    BOOL ok=TRUE;
    do {
        if (!wcscmp(entry.cFileName,L".") || !wcscmp(entry.cFileName,L"..")) continue;
        swprintf(path+len,32768-len,L"\\%ls",entry.cFileName);
        enum EntryKind kind=image_entry(path+base+1);
        BOOL directory=(entry.dwFileAttributes&FILE_ATTRIBUTE_DIRECTORY)!=0;
        if (!kind && owner==LEGACY && prior && !(entry.dwFileAttributes&(FILE_ATTRIBUTE_DIRECTORY|FILE_ATTRIBUTE_REPARSE_POINT))
                && retired_file(prior,path,base)) kind=FILE_ENTRY;
        DWORD conflict=entry.dwFileAttributes&FILE_ATTRIBUTE_REPARSE_POINT ? ERROR_REPARSE_POINT_ENCOUNTERED
            : owner==QUARANTINE ? 0 : owner==FRESH || (!kind && owner==LEGACY) ? ERROR_DIR_NOT_EMPTY
            : kind && (kind==DIRECTORY_ENTRY)!=directory ? ERROR_DIRECTORY : 0;
        if (!conflict && kind==FILE_ENTRY && owner!=QUARANTINE) conflict=replaceable_file(path);
        ok=!conflict;
        if (conflict) issue_at(L"Check folder contents",path,conflict);
        if (ok && directory) ok=directory_owned(path,base,owner,prior);
        path[len]=0;
    } while (ok && FindNextFileW(h,&entry));
    if (ok && GetLastError()!=ERROR_NO_MORE_FILES) {
        issue_at(L"List installation folder",path,GetLastError()); ok=FALSE;
    }
    FindClose(h); return ok;
}
static BOOL fish_config(const WCHAR *root) {
    WCHAR path[MAX_PATH];
    if (wcslen(root)>MAX_PATH-55) return FALSE;
    swprintf(path,MAX_PATH,L"%ls\\app\\Fish.cfg",root);
    if (!safe_local_path(path)) return FALSE;
    HANDLE f=CreateFileW(path,GENERIC_READ,FILE_SHARE_READ,NULL,OPEN_EXISTING,FILE_FLAG_OPEN_REPARSE_POINT,NULL);
    if (f==INVALID_HANDLE_VALUE) return FALSE;
    char cfg[4096]; DWORD n=0;
    BOOL ok=ReadFile(f,cfg,sizeof(cfg)-1,&n,NULL);
    CloseHandle(f);
    cfg[n]=0;
    return ok && strstr(cfg,"app.mainclass=fish.Main") && strstr(cfg,"app.classpath=$APPDIR\\Fish.jar");
}
static BOOL partial_fish(const WCHAR *root) {
    WCHAR path[MAX_PATH];
    if (!safe_local_path(root) || wcslen(root)>MAX_PATH-55) return FALSE;
    BOOL incomplete=FALSE;
    for (unsigned i=0;startup_files[i].path;i++) {
        swprintf(path,MAX_PATH,L"%ls\\%ls",root,startup_files[i].path);
        WIN32_FILE_ATTRIBUTE_DATA attr;
        if (!GetFileAttributesExW(path,GetFileExInfoStandard,&attr)) {
            DWORD e=GetLastError();
            if (e!=ERROR_FILE_NOT_FOUND && e!=ERROR_PATH_NOT_FOUND) return FALSE;
            incomplete=TRUE;
        } else if (attr.dwFileAttributes&FILE_ATTRIBUTE_REPARSE_POINT) return FALSE;
        else if ((attr.dwFileAttributes&FILE_ATTRIBUTE_DIRECTORY) || (!attr.nFileSizeHigh && !attr.nFileSizeLow)) incomplete=TRUE;
    }
    if (!incomplete) return FALSE;
    swprintf(path,MAX_PATH,L"%ls\\Fish.exe",root);
    return (safe_local_path(path) && version_ok(path)) || fish_config(root);
}
static DWORD quarantine_folder(const WCHAR *root,WCHAR backup[MAX_PATH]) {
    WCHAR to[MAX_PATH];
    if (!safe_local_path(root) || !unique_child(root,L".backup-",to)) return ERROR_BAD_PATHNAME;
    if (!MoveFileExW(root,to,MOVEFILE_WRITE_THROUGH)) return GetLastError();
    wcscpy(backup,to); return ERROR_SUCCESS;
}
static DWORD restore_quarantine(const WCHAR *root,WCHAR backup[MAX_PATH]) {
    if (!*backup || !safe_local_path(backup) || !safe_local_path(root)) return ERROR_BAD_PATHNAME;
    /* Never delete files from an unsuccessful transaction, even if they look owned. */
    if (!RemoveDirectoryW(root)) {
        DWORD err=GetLastError();
        if (err!=ERROR_FILE_NOT_FOUND && err!=ERROR_PATH_NOT_FOUND) return err;
    }
    if (!MoveFileExW(backup,root,MOVEFILE_WRITE_THROUGH)) return GetLastError();
    *backup=0; return ERROR_SUCCESS;
}
static BOOL contains_data(const WCHAR *root) {
    WCHAR canonical[MAX_PATH]; size_t n=wcslen(root);
    if (!*data_directory) return FALSE;
    DWORD len=GetFullPathNameW(data_directory,MAX_PATH,canonical,NULL);
    if (!len || len>=MAX_PATH || !safe_local_path(canonical)) return TRUE;
    return !_wcsnicmp(root,canonical,n) && (!canonical[n] || canonical[n]==L'\\');
}
static DWORD prepare_image(WCHAR path[32768],PriorImage *prior,BOOL same) {
    size_t base=wcslen(path);
    BOOL registered=*prior->product!=0, verified=prior->db!=0;
    /* A different ProductCode does not imply a recursive uninstall. Only
       trust the matching MSI cached by Windows Installer to make that call. */
    enum ImageOwner owner=!registered ? FRESH : same || (verified && !prior->recursive) ? CURRENT : LEGACY;
    if (directory_owned(path,base,owner,prior)) return ERROR_SUCCESS;
    DWORD conflict=problem_code;
    if (conflict!=ERROR_DIR_NOT_EMPTY && conflict!=ERROR_DIRECTORY) return conflict;
    BOOL recover_registered=verified && fish_config(path);
    BOOL recover_partial=!registered && !system_wide_mode && !_wcsicmp(path,user_default_dest) && partial_fish(path);
    if ((!recover_registered && !recover_partial) || *quarantine_path) return conflict;
    if (contains_data(path)) {
        issue_at(L"Keep the active Fish data directory in place",path,ERROR_DIR_NOT_EMPTY);
        return ERROR_DIR_NOT_EMPTY;
    }
    if (!directory_owned(path,base,QUARANTINE,NULL)) return problem_code;
    if (recover_partial && !allow_quarantine) return FISH_PARTIAL_FOLDER;
    issue_at(L"Keep a backup of the original Fish folder",path,0);
    return quarantine_folder(path,quarantine_path);
}
static DWORD package_product(const WCHAR *msi,WCHAR code[39]) {
    MSIHANDLE db=0,view=0,rec=0; DWORD size=39;
    DWORD err=MsiOpenDatabaseW(msi,MSIDBOPEN_READONLY,&db);
    if (!err) err=MsiDatabaseOpenViewW(db,L"SELECT `Value` FROM `Property` WHERE `Property`='ProductCode'",&view);
    if (!err) err=MsiViewExecute(view,0);
    if (!err) err=MsiViewFetch(view,&rec);
    if (!err) err=MsiRecordGetStringW(rec,1,code,&size);
    if (!err && size!=38) err=ERROR_BAD_CONFIGURATION;
    if (rec) MsiCloseHandle(rec);
    if (view) MsiCloseHandle(view);
    if (db) MsiCloseHandle(db);
    return err;
}
static DWORD check_registered(const WCHAR *dest,const WCHAR *current,WCHAR previous[39]) {
    WCHAR product[39],loc[MAX_PATH],assignment[4];
    for (DWORD i=0;;i++) {
        DWORD e=MsiEnumRelatedProductsW(FISH_UPGRADE,0,i,product);
        if (e==ERROR_NO_MORE_ITEMS) break;
        if (e) return e;
        DWORD l=MAX_PATH,a=4;
        if (MsiGetProductInfoW(product,INSTALLPROPERTY_INSTALLLOCATION,loc,&l) || !l ||
            MsiGetProductInfoW(product,INSTALLPROPERTY_ASSIGNMENTTYPE,assignment,&a)) return ERROR_BAD_CONFIGURATION;
        trim_trailing_slash(loc);
        if ((assignment[0]==L'1')!=system_wide_mode) {
            if (!_wcsicmp(loc,dest)) return ERROR_BAD_CONFIGURATION;
            continue;
        }
        if (*previous || _wcsicmp(loc,dest)) return ERROR_BAD_CONFIGURATION;
        wcscpy(previous,product);
    }
    /* A half-removed registration may no longer be enumerated as an upgrade. */
    if (!*previous && ((current && MsiQueryProductStateW(current)==INSTALLSTATE_DEFAULT) ||
            MsiQueryProductStateW(RELEASED_PRODUCT)==INSTALLSTATE_DEFAULT)) return ERROR_BAD_CONFIGURATION;
    return ERROR_SUCCESS;
}
static DWORD run_package(const WCHAR *path,const WCHAR *options) {
    issue_at(*options ? L"Repair Windows Installer files from the verified MSI" : L"Install the verified MSI",path,0);
    WCHAR program[MAX_PATH],command[2048]=L"";
    UINT len=GetSystemDirectoryW(program,MAX_PATH);
    if (!len || len>=MAX_PATH-14) return ERROR_BAD_PATHNAME;
    wcscat(program,L"\\msiexec.exe");
    if (!fish_quote(command,2048,program)) return ERROR_INVALID_PARAMETER;
    wcscat(command,L" /i ");
    if (!fish_quote(command,2048,path)) return ERROR_INVALID_PARAMETER;
    wcscat(command,L" /qn /norestart MSIRESTARTMANAGERCONTROL=Disable ");
    wcscat(command,options);
    wcscat(command,system_wide_mode ? L" ALLUSERS=1 MSIINSTALLPERUSER=\"\" INSTALLDIR=" : L" ALLUSERS=2 MSIINSTALLPERUSER=1 INSTALLDIR=");
    if (!fish_quote(command,2048,destination)) return ERROR_INVALID_PARAMETER;
    STARTUPINFOW si={.cb=sizeof(si)}; PROCESS_INFORMATION pi;
    if (!CreateProcessW(program,command,NULL,NULL,FALSE,CREATE_NO_WINDOW,NULL,NULL,&si,&pi)) return GetLastError();
    CloseHandle(pi.hThread);
    DWORD wait=WaitForSingleObject(pi.hProcess,5*60*1000),result=ERROR_TIMEOUT;
    if (wait==WAIT_OBJECT_0 && !GetExitCodeProcess(pi.hProcess,&result)) result=GetLastError();
    if (wait==WAIT_FAILED) result=GetLastError();
    CloseHandle(pi.hProcess); return result;
}
typedef DWORD (*PackageRunner)(const WCHAR *,const WCHAR *);
static DWORD transact(PackageRunner run,const WCHAR *source,BOOL same,const WCHAR *legacy,BOOL recache_first) {
    /* 'a' also replaces a corrupt launcher configuration with the same version
       or a newer timestamp; 'v' recaches from this verified MSI, not old TEMP. */
    DWORD result=recache_first ? ERROR_INSTALL_SOURCE_ABSENT : run(source,same ? L"REINSTALL=ALL REINSTALLMODE=vamus" : L"");
    if (result==ERROR_INSTALL_SOURCE_ABSENT && legacy && *legacy && !same) {
        result=run(legacy,L"REINSTALL=ALL REINSTALLMODE=vomus");
        if (!result) result=run(source,L"");
        else if (result==ERROR_SUCCESS_REBOOT_REQUIRED) result=ERROR_FAIL_REBOOT_REQUIRED;
    }
    return result;
}
static BOOL missing_local_package(const WCHAR *product) {
    WCHAR local[MAX_PATH],code[39]; DWORD size=MAX_PATH;
    return MsiGetProductInfoW(product,INSTALLPROPERTY_LOCALPACKAGE,local,&size)!=ERROR_SUCCESS
        || !size || package_product(local,code)!=ERROR_SUCCESS || _wcsicmp(product,code)!=0;
}
static void released_inventory(PriorImage *prior,const WCHAR *source) {
    WCHAR package[39],version[32]; DWORD p=ARRAYSIZE(package),v=ARRAYSIZE(version);
    if (!prior->db && !MsiGetProductInfoW(prior->product,INSTALLPROPERTY_PACKAGECODE,package,&p) && p==38
            && !MsiGetProductInfoW(prior->product,INSTALLPROPERTY_VERSIONSTRING,version,&v) && !wcscmp(version,L"0.10.4"))
        open_inventory(prior,source,package,version);
}
static BOOL shortcut_available(const GUID *folder_id,const WCHAR *relative,const WCHAR *target) {
    PWSTR folder=NULL; WCHAR file[MAX_PATH],value[MAX_PATH];
    if (FAILED(SHGetKnownFolderPath(folder_id,0,NULL,&folder))) return FALSE;
    BOOL valid=wcslen(folder)+wcslen(relative)<MAX_PATH;
    if (valid) swprintf(file,MAX_PATH,L"%ls%ls",folder,relative);
    CoTaskMemFree(folder);
    if (!valid) return FALSE;
    DWORD attr=GetFileAttributesW(file);
    if (attr==INVALID_FILE_ATTRIBUTES) {
        DWORD err=GetLastError();
        if (err==ERROR_FILE_NOT_FOUND || err==ERROR_PATH_NOT_FOUND) return TRUE;
        issue_at(L"Read existing shortcut",file,err); return FALSE;
    }
    if (attr&(FILE_ATTRIBUTE_DIRECTORY|FILE_ATTRIBUTE_REPARSE_POINT)) {
        issue_at(L"Check existing shortcut",file,ERROR_ALREADY_EXISTS); return FALSE;
    }
    IShellLinkW *link=NULL; IPersistFile *persist=NULL;
    valid=SUCCEEDED(CoCreateInstance(&CLSID_ShellLink,NULL,CLSCTX_INPROC_SERVER,&IID_IShellLinkW,(void **)&link))
        && SUCCEEDED(IShellLinkW_QueryInterface(link,&IID_IPersistFile,(void **)&persist))
        && SUCCEEDED(IPersistFile_Load(persist,file,STGM_READ))
        && IShellLinkW_GetPath(link,value,MAX_PATH,NULL,SLGP_RAWPATH)==S_OK && !_wcsicmp(value,target)
        && SUCCEEDED(IShellLinkW_GetArguments(link,value,MAX_PATH)) && !*value;
    if (persist) IPersistFile_Release(persist);
    if (link) IShellLinkW_Release(link);
    if (!valid) issue_at(L"Check existing shortcut",file,ERROR_ALREADY_EXISTS);
    return valid;
}
static DWORD run_msi(void) {
    WCHAR self[MAX_PATH],cache[MAX_PATH],source[MAX_PATH],legacy[MAX_PATH]=L"",cur[39],prev[39]=L"",target[MAX_PATH];
    WCHAR *walk=HeapAlloc(GetProcessHeap(),0,32768*sizeof(WCHAR));
    if (!walk) return ERROR_OUTOFMEMORY;
    HANDLE input=INVALID_HANDLE_VALUE,hold=INVALID_HANDLE_VALUE,old=INVALID_HANDLE_VALUE,guard=INVALID_HANDLE_VALUE;
    PriorImage prior={.product=prev,.attempted=TRUE,.same_version=TRUE};
    PWSTR base=NULL; DWORD result=ERROR_BAD_PATHNAME;
    BOOL recache_first=FALSE,quarantined=FALSE;
    issue_at(L"Validate install destination",destination,0);
    if ((result=local_path_error(destination))) goto done;
    result=ERROR_BAD_PATHNAME;
    if (wcslen(destination)>MAX_PATH-30) goto done;
    if (FAILED(SHGetKnownFolderPath(system_wide_mode ? &FOLDERID_ProgramFiles : &FOLDERID_LocalAppData,
            0,NULL,&base)) || wcslen(base)>MAX_PATH-135) goto done;
    if (system_wide_mode && (_wcsnicmp(destination,base,wcslen(base)) || destination[wcslen(base)]!=L'\\')) goto done;
    if (system_wide_mode) {
        issue_at(L"Require an existing all-users Fish installation",destination,0);
        if ((result=check_registered(destination,NULL,prev))) goto done;
        if (!*prev) { result=ERROR_UNKNOWN_PRODUCT; goto done; }
        *prev=0;
        result=ERROR_BAD_PATHNAME;
    }
    swprintf(target,MAX_PATH,L"%ls\\Fish.exe",destination);
    if (running_target(target)) { result=ERROR_SHARING_VIOLATION; issue_at(L"Check running Fish",target,0); goto done; }
    HRESULT com=CoInitializeEx(NULL,COINIT_APARTMENTTHREADED);
    BOOL links=shortcut_available(system_wide_mode ? &FOLDERID_PublicDesktop : &FOLDERID_Desktop,L"\\Fish.lnk",target)
        && shortcut_available(system_wide_mode ? &FOLDERID_CommonPrograms : &FOLDERID_Programs,L"\\Fish\\Fish.lnk",target);
    if (SUCCEEDED(com)) CoUninitialize();
    if (!links) { result=problem_code ? problem_code : ERROR_ALREADY_EXISTS; goto done; }
    swprintf(cache,MAX_PATH,L"%ls\\Fish Setup Sources",base);
    issue_at(L"Lock the setup cache for this transaction",cache,0);
    if ((result=cache_directory(cache))) goto done;
    WCHAR lock[MAX_PATH]; swprintf(lock,MAX_PATH,L"%ls\\setup.lock",cache);
    issue_at(L"Lock the setup cache for this transaction",lock,0);
    if ((result=local_path_error(lock))) goto done;
    guard=CreateFileW(lock,GENERIC_READ,0,NULL,OPEN_ALWAYS,FILE_FLAG_OPEN_REPARSE_POINT,NULL);
    if (guard==INVALID_HANDLE_VALUE) { result=GetLastError(); goto done; }
    BY_HANDLE_FILE_INFORMATION guard_info;
    if (!GetFileInformationByHandle(guard,&guard_info)) { result=GetLastError(); goto done; }
    if (guard_info.dwFileAttributes&(FILE_ATTRIBUTE_DIRECTORY|FILE_ATTRIBUTE_REPARSE_POINT) || guard_info.nNumberOfLinks!=1) {
        result=ERROR_BAD_PATHNAME; goto done;
    }
    issue_at(L"Read embedded verified MSI",NULL,0);
    DWORD self_length=GetModuleFileNameW(NULL,self,MAX_PATH);
    if (!self_length || self_length>=MAX_PATH) { result=ERROR_BAD_PATHNAME; goto done; }
    input=CreateFileW(self,GENERIC_READ,FILE_SHARE_READ,NULL,OPEN_EXISTING,FILE_ATTRIBUTE_NORMAL,NULL);
    Footer current; ULONGLONG offset;
    if (input==INVALID_HANDLE_VALUE || !payload(input,&current,&offset)) { result=ERROR_CRC; goto done; }
    issue_at(L"Cache the verified MSI",cache,0);
    result=stage_source(input,offset,&current,cache,L"Fish-" FISH_VERSION L".msi",source,&hold);
    if (result) goto done;
    issue_at(L"Read package identity",source,0);
    if ((result=package_product(source,cur))) goto done;
    issue_at(L"Match Windows Installer registration",destination,0);
    if ((result=check_registered(destination,cur,prev))) goto done;
    if (system_wide_mode && !*prev) { result=ERROR_UNKNOWN_PRODUCT; goto done; }
    if (!_wcsicmp(prev,RELEASED_PRODUCT) && !legacy_root_matches(destination,L"0.10.4")) { result=ERROR_BAD_CONFIGURATION; goto done; }
    if (*prev) registered_inventory(&prior,destination);
    if (!_wcsicmp(prev,RELEASED_PRODUCT) && offset>=released_msi.length) {
        BYTE hash[32];
        if (fish_hash(input,offset-released_msi.length,released_msi.length,hash) && !memcmp(hash,released_msi.hash,32)) {
            issue_at(L"Cache the original Fish 0.10.4 MSI",cache,0);
            result=stage_source(input,offset-released_msi.length,&released_msi,cache,L"Fish-0.10.4.msi",legacy,&old);
            if (result) goto done;
            released_inventory(&prior,legacy);
        }
    }
    wcscpy(walk,destination);
    BOOL already_quarantined=*quarantine_path!=0;
    result=prepare_image(walk,&prior,!_wcsicmp(prev,cur));
    close_inventory(&prior);
    if (result) goto done;
    quarantined=!already_quarantined && *quarantine_path;
    if (*legacy) {
        WCHAR dir[MAX_PATH]; wcscpy(dir,legacy); *wcsrchr(dir,L'\\')=0;
        result=MsiSourceListAddSourceExW(prev,NULL,system_wide_mode ? MSIINSTALLCONTEXT_MACHINE : MSIINSTALLCONTEXT_USERUNMANAGED,
                MSICODE_PRODUCT|MSISOURCETYPE_NETWORK,dir,1);
        recache_first=result!=ERROR_SUCCESS || missing_local_package(prev);
    }
    if (window) PostMessageW(window,PHASE,1,0);
    result=transact(run_package,source,!_wcsicmp(prev,cur),legacy,recache_first);
    if (result==ERROR_SUCCESS) {
        if (window) PostMessageW(window,PHASE,2,0);
        if (!startup_intact(destination)) {
            issue_at(L"Verify the installed launcher, config and runtime",destination,0);
            result=ERROR_PRODUCT_VERSION;
        }
    }
done:
    if (quarantined && result && result!=ERROR_TIMEOUT && result!=ERROR_SUCCESS_REBOOT_REQUIRED
            && result!=ERROR_PRODUCT_VERSION && MsiQueryProductStateW(cur)!=INSTALLSTATE_DEFAULT) {
        DWORD restore=restore_quarantine(destination,quarantine_path);
        if (restore) issue_at(L"Restore the original folder; both copies were kept",quarantine_path,restore);
    }
    if (base) CoTaskMemFree(base);
    if (old!=INVALID_HANDLE_VALUE) CloseHandle(old);
    if (hold!=INVALID_HANDLE_VALUE) CloseHandle(hold);
    if (input!=INVALID_HANDLE_VALUE) CloseHandle(input);
    if (guard!=INVALID_HANDLE_VALUE) CloseHandle(guard);
    close_inventory(&prior);
    HeapFree(GetProcessHeap(),0,walk); return result;
}
