/* Windows Installer removes installed components; setup clears whatever else an earlier copy left in
   Fish's own folder. Setup owns immutable source files outside INSTALLDIR, so rollback and future
   maintenance can read them. */
static void issue_at(const WCHAR *step,const WCHAR *path,DWORD code) {
    problem_step=step; problem_code=code;
    wcsncpy(problem_path,path ? path : L"",MAX_PATH-1); problem_path[MAX_PATH-1]=0;
    for (WCHAR *p=problem_path;*p;p++) if (*p<32 || (*p>=0x202a && *p<=0x202e) || (*p>=0x2066 && *p<=0x2069)) *p=L'?';
    /* Every step setup names for a person is also a line in its log. */
    if (code) setup_log(L"%ls: %ls (Windows code %lu)",step,problem_path,(unsigned long)code);
    else setup_log(L"%ls%ls%ls",step,*problem_path ? L": " : L"",problem_path);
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
/* The launcher, the bundled Java runtime and anything else that ships in the image. Another program
   that happens to run from the same folder is not Fish's to close. */
static BOOL fish_program(const WCHAR *relative) {
    return !_wcsicmp(relative,L"Fish.exe") || !_wcsnicmp(relative,L"runtime\\",8) || image_entry(relative)==FILE_ENTRY;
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
/* Fish keeps its settings in workspace.xml. A folder holding that file is someone's Fish settings, whether
   or not this run was told about it, and nothing setup clears ever includes it. */
static BOOL settings_here(const WCHAR *path) {
    size_t len=wcslen(path);
    if (len+15>=32768) return FALSE;
    WCHAR *probe=HeapAlloc(GetProcessHeap(),0,(len+15)*sizeof(WCHAR));
    if (!probe) return TRUE;
    swprintf(probe,len+15,L"%ls\\workspace.xml",path);
    DWORD attr=GetFileAttributesW(probe);
    HeapFree(GetProcessHeap(),0,probe);
    return attr!=INVALID_FILE_ATTRIBUTES && !(attr&FILE_ATTRIBUTE_DIRECTORY);
}
/* The settings directory this run was told about. 2: this is it; 1: it lies somewhere inside; 0: neither. */
static int declared_relation(const WCHAR *path) {
    WCHAR canonical[MAX_PATH];
    if (!*data_directory) return 0;
    DWORD len=GetFullPathNameW(data_directory,MAX_PATH,canonical,NULL);
    if (!len || len>=MAX_PATH) return 0;
    size_t n=wcslen(path);
    if (_wcsnicmp(path,canonical,n)) return 0;
    return !canonical[n] ? 2 : canonical[n]==L'\\' ? 1 : 0;
}
/* 2: a settings directory; 1: the one Fish named lies somewhere inside; 0: neither. */
static int data_relation(const WCHAR *path) {
    return settings_here(path) ? 2 : declared_relation(path);
}
/* Finds a settings directory at or below `path`, never looking through a link. */
static BOOL find_settings(WCHAR path[32768],int depth,WCHAR found[MAX_PATH]) {
    size_t len=wcslen(path);
    if (data_relation(path)==2) {
        if (found) { if (len>=MAX_PATH) return TRUE; wcscpy(found,path); }
        return TRUE;
    }
    if (depth>48 || len+3>=32768) return FALSE;
    wcscpy(path+len,L"\\*");
    WIN32_FIND_DATAW entry; HANDLE h=FindFirstFileW(path,&entry);
    path[len]=0;
    if (h==INVALID_HANDLE_VALUE) return FALSE;
    BOOL any=FALSE;
    do {
        if (!wcscmp(entry.cFileName,L".") || !wcscmp(entry.cFileName,L"..")) continue;
        if (!(entry.dwFileAttributes&FILE_ATTRIBUTE_DIRECTORY) || (entry.dwFileAttributes&FILE_ATTRIBUTE_REPARSE_POINT)) continue;
        if (len+wcslen(entry.cFileName)+2>=32768) continue;
        path[len]=L'\\'; wcscpy(path+len+1,entry.cFileName);
        any=find_settings(path,depth+1,found);
        path[len]=0;
    } while (!any && FindNextFileW(h,&entry));
    FindClose(h); return any;
}
static BOOL holds_settings(const WCHAR *folder) {
    WCHAR *walk=HeapAlloc(GetProcessHeap(),0,32768*sizeof(WCHAR));
    if (!walk) return TRUE;
    wcscpy(walk,folder);
    BOOL any=find_settings(walk,0,NULL);
    HeapFree(GetProcessHeap(),0,walk); return any;
}
/* Deletes one entry and everything under it without following links: a junction or symbolic link is
   unlinked and its target is never entered. A settings directory, and so every folder on the way to it,
   stays; `kept` reports that. The path carries a \\?\ prefix so deep leftovers can be reached. */
static DWORD purge_walk(WCHAR path[32768],BOOL *kept) {
    size_t len=wcslen(path);
    DWORD attr=GetFileAttributesW(path);
    if (attr==INVALID_FILE_ATTRIBUTES) {
        DWORD e=GetLastError();
        return e==ERROR_FILE_NOT_FOUND || e==ERROR_PATH_NOT_FOUND ? ERROR_SUCCESS : e;
    }
    BOOL directory=(attr&FILE_ATTRIBUTE_DIRECTORY)!=0,link=(attr&FILE_ATTRIBUTE_REPARSE_POINT)!=0;
    /* Removing a link only unlinks it, so a link is kept just when it is the very path Fish opens its settings from. */
    if (directory && (link ? declared_relation(path+4) : data_relation(path+4))==2) { *kept=TRUE; return ERROR_SUCCESS; }
    if (attr&FILE_ATTRIBUTE_READONLY) SetFileAttributesW(path,attr&~(DWORD)FILE_ATTRIBUTE_READONLY);
    if (!directory) return DeleteFileW(path) ? ERROR_SUCCESS : GetLastError();
    if (!link) {
        if (len+3>=32768) return ERROR_FILENAME_EXCED_RANGE;
        wcscpy(path+len,L"\\*");
        WIN32_FIND_DATAW entry; HANDLE h=FindFirstFileW(path,&entry);
        path[len]=0;
        if (h==INVALID_HANDLE_VALUE) return GetLastError();
        DWORD err=ERROR_SUCCESS; BOOL inner=FALSE;
        do {
            if (!wcscmp(entry.cFileName,L".") || !wcscmp(entry.cFileName,L"..")) continue;
            if (len+wcslen(entry.cFileName)+2>=32768) { err=ERROR_FILENAME_EXCED_RANGE; break; }
            path[len]=L'\\'; wcscpy(path+len+1,entry.cFileName);
            err=purge_walk(path,&inner);
            path[len]=0;
        } while (!err && FindNextFileW(h,&entry));
        if (!err && GetLastError()!=ERROR_NO_MORE_FILES) err=GetLastError();
        FindClose(h);
        if (err) return err;
        if (inner) { *kept=TRUE; return ERROR_SUCCESS; }
    }
    return RemoveDirectoryW(path) ? ERROR_SUCCESS : GetLastError();
}
static DWORD purge_tree(const WCHAR *target) {
    if (wcslen(target)<4 || wcslen(target)>=MAX_PATH || target[1]!=L':' || target[2]!=L'\\') return ERROR_BAD_PATHNAME;
    WCHAR *walk=HeapAlloc(GetProcessHeap(),0,32768*sizeof(WCHAR));
    if (!walk) return ERROR_OUTOFMEMORY;
    DWORD err=ERROR_SUCCESS;
    /* A scanner can hold a just-closed file for a moment. */
    for (int attempt=0;attempt<4;attempt++) {
        BOOL kept=FALSE;
        swprintf(walk,32768,L"\\\\?\\%ls",target);
        err=purge_walk(walk,&kept);
        if (err!=ERROR_SHARING_VIOLATION && err!=ERROR_ACCESS_DENIED && err!=ERROR_DIR_NOT_EMPTY && err!=ERROR_LOCK_VIOLATION) break;
        Sleep(250*(attempt+1));
    }
    HeapFree(GetProcessHeap(),0,walk);
    return err;
}
static BOOL cleanable(DWORD code) {
    return code==ERROR_DIR_NOT_EMPTY || code==ERROR_DIRECTORY || code==ERROR_REPARSE_POINT_ENCOUNTERED || code==ERROR_TOO_MANY_LINKS;
}
static BOOL walk_folder(WCHAR path[32768],size_t base,enum ImageOwner owner,PriorImage *prior,BOOL clear) {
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
        BOOL directory=(entry.dwFileAttributes&FILE_ATTRIBUTE_DIRECTORY)!=0;
        BOOL plain=directory && !(entry.dwFileAttributes&FILE_ATTRIBUTE_REPARSE_POINT);
        int keep=!directory ? 0 : declared_relation(path)==2 ? 2 : !plain ? 0 : settings_here(path) ? 2
            : declared_relation(path) || holds_settings(path) ? 1 : 0;
        if (keep==2) { path[len]=0; continue; }
        enum EntryKind kind=image_entry(path+base+1);
        if (keep) {
            ok=walk_folder(path,base,owner,prior,clear);
            path[len]=0;
            continue;
        }
        if (!kind && owner==LEGACY && prior && !(entry.dwFileAttributes&(FILE_ATTRIBUTE_DIRECTORY|FILE_ATTRIBUTE_REPARSE_POINT))
                && retired_file(prior,path,base)) kind=FILE_ENTRY;
        DWORD conflict=entry.dwFileAttributes&FILE_ATTRIBUTE_REPARSE_POINT ? ERROR_REPARSE_POINT_ENCOUNTERED
            : owner==QUARANTINE ? 0 : owner==FRESH || (!kind && owner==LEGACY) ? ERROR_DIR_NOT_EMPTY
            : kind && (kind==DIRECTORY_ENTRY)!=directory ? ERROR_DIRECTORY : 0;
        if (!conflict && kind==FILE_ENTRY && owner!=QUARANTINE) conflict=replaceable_file(path);
        if (conflict && clear && cleanable(conflict)) {
            /* Whatever stands in Fish's way inside its own folder is removed, not reported. */
            issue_at(L"Remove a leftover file",path,0);
            conflict=purge_tree(path);
            if (!conflict) { path[len]=0; continue; }
        }
        ok=!conflict;
        if (conflict) issue_at(L"Check folder contents",path,conflict);
        if (ok && directory) ok=walk_folder(path,base,owner,prior,clear);
        path[len]=0;
    } while (ok && FindNextFileW(h,&entry));
    if (ok && GetLastError()!=ERROR_NO_MORE_FILES) {
        issue_at(L"List installation folder",path,GetLastError()); ok=FALSE;
    }
    FindClose(h); return ok;
}
static BOOL directory_owned(WCHAR path[32768],size_t base,enum ImageOwner owner,PriorImage *prior) {
    return walk_folder(path,base,owner,prior,FALSE);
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
static BOOL present(const WCHAR *folder,const WCHAR *relative) {
    WCHAR path[MAX_PATH];
    if (wcslen(folder)+wcslen(relative)+2>=MAX_PATH) return FALSE;
    swprintf(path,MAX_PATH,L"%ls\\%ls",folder,relative);
    return GetFileAttributesW(path)!=INVALID_FILE_ATTRIBUTES;
}
/* Setup only ever clears a folder that is recognisably Fish's own: its standard or registered location, or
   one that holds a Fish image. Any other folder with files in it is left exactly as it is. */
static BOOL fish_folder(const WCHAR *path,BOOL registered) {
    if (registered || (*user_default_dest && !_wcsicmp(path,user_default_dest))
            || (*machine_default_dest && !_wcsicmp(path,machine_default_dest))) return TRUE;
    return fish_config(path) || partial_fish(path) || (present(path,L"Fish.exe") && present(path,L"app\\Fish.jar"))
        || present(path,L".fish-script-image");
}
static DWORD prepare_image(WCHAR path[32768],PriorImage *prior,BOOL same) {
    size_t base=wcslen(path);
    BOOL registered=*prior->product!=0, verified=prior->db!=0;
    /* A different ProductCode does not imply a recursive uninstall. Only
       trust the matching MSI cached by Windows Installer to make that call. */
    enum ImageOwner owner=!registered ? FRESH : same || (verified && !prior->recursive) ? CURRENT : LEGACY;
    if (directory_owned(path,base,owner,prior)) return ERROR_SUCCESS;
    DWORD conflict=problem_code;
    if (!cleanable(conflict)) return conflict;
    /* Settings stored directly in this folder are indistinguishable from leftovers, so nothing here is cleared. */
    if (!fish_folder(path,registered) || data_relation(path)==2) return ERROR_DIR_NOT_EMPTY;
    /* Set the whole folder aside rather than deleting first: a failed install can then put it back,
       and it is deleted once the new copy has been verified. */
    if (!holds_settings(path) && !*quarantine_path) {
        issue_at(L"Set the previous Fish files aside",path,0);
        if (!quarantine_folder(path,quarantine_path)) return ERROR_SUCCESS;
    }
    /* The folder is in use or holds Fish settings: remove only what is in the way, in place. */
    issue_at(L"Remove leftover files",path,0);
    if (walk_folder(path,base,owner,prior,TRUE) && directory_owned(path,base,owner,prior)) return ERROR_SUCCESS;
    return problem_code ? problem_code : ERROR_DIR_NOT_EMPTY;
}
/* An older Fish MSI deletes its whole folder when it is replaced. Settings kept inside that folder are
   moved beside it for the duration and returned afterwards. */
static struct { WCHAR from[MAX_PATH],to[MAX_PATH]; } sheltered[4];
static int shelters;
static DWORD shelter_data(const WCHAR *folder) {
    WCHAR *walk=HeapAlloc(GetProcessHeap(),0,32768*sizeof(WCHAR));
    if (!walk) return ERROR_OUTOFMEMORY;
    DWORD result=ERROR_SUCCESS;
    for (;;) {
        WCHAR found[MAX_PATH]=L"";
        wcscpy(walk,folder);
        if (!find_settings(walk,0,found)) break;
        /* Settings stored loose in the installation folder itself, or more places than can be tracked. */
        if (!*found || !_wcsicmp(found,folder) || shelters>=4) { result=ERROR_DIR_NOT_EMPTY; break; }
        if (!safe_local_path(found) || !unique_child(folder,L".settings-",sheltered[shelters].to)) { result=ERROR_BAD_PATHNAME; break; }
        issue_at(L"Keep your Fish settings safe during the update",found,0);
        if (!MoveFileExW(found,sheltered[shelters].to,MOVEFILE_WRITE_THROUGH)) { result=GetLastError(); break; }
        wcscpy(sheltered[shelters++].from,found);
    }
    HeapFree(GetProcessHeap(),0,walk); return result;
}
static void return_data(void) {
    WCHAR canonical[MAX_PATH]=L"",parent[MAX_PATH];
    if (*data_directory) {
        DWORD len=GetFullPathNameW(data_directory,MAX_PATH,canonical,NULL);
        if (!len || len>=MAX_PATH) *canonical=0;
    }
    while (shelters>0) {
        shelters--;
        const WCHAR *from=sheltered[shelters].from,*to=sheltered[shelters].to;
        wcscpy(parent,from);
        WCHAR *cut=wcsrchr(parent,L'\\');
        if (cut) { *cut=0; SHCreateDirectoryExW(NULL,parent,NULL); }
        if (MoveFileExW(to,from,MOVEFILE_WRITE_THROUGH)) continue;
        /* Never lose track of the settings: they stay where they were put, Details names the place,
           and Fish is opened from there when they are the ones it was using. */
        issue_at(L"Return your Fish settings",to,GetLastError());
        if (*canonical && !_wcsicmp(canonical,from)) wcscpy(data_directory,to);
    }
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
/* Absent, or an empty directory. */
static BOOL vacant(const WCHAR *folder) {
    WCHAR search[MAX_PATH+2];
    if (wcslen(folder)<4 || wcslen(folder)>=MAX_PATH-2) return FALSE;
    DWORD attr=GetFileAttributesW(folder);
    if (attr==INVALID_FILE_ATTRIBUTES) return GetLastError()==ERROR_FILE_NOT_FOUND || GetLastError()==ERROR_PATH_NOT_FOUND;
    if (!(attr&FILE_ATTRIBUTE_DIRECTORY) || (attr&FILE_ATTRIBUTE_REPARSE_POINT)) return FALSE;
    swprintf(search,MAX_PATH+2,L"%ls\\*",folder);
    WIN32_FIND_DATAW entry; HANDLE h=FindFirstFileW(search,&entry);
    if (h==INVALID_HANDLE_VALUE) return FALSE;
    BOOL empty=TRUE;
    do { if (wcscmp(entry.cFileName,L".") && wcscmp(entry.cFileName,L"..")) empty=FALSE; } while (empty && FindNextFileW(h,&entry));
    FindClose(h); return empty;
}
#include "fish-setup-records.h"
/* Fish is already installed somewhere other than the folder asked for. Setup goes there and starts over,
   so that everything it checks and protects is the folder Windows Installer will really work in. */
static DWORD follow_registration(const Registration *found) {
    issue_at(L"Use the folder Fish is already installed in",found->adopt,0);
    wcscpy(destination,found->adopt); normalize_destination();
    registered_installation=TRUE;
    if (window) PostMessageW(window,RELOCATED,0,0);
    return ERROR_RETRY;
}
static DWORD launch_package(const WCHAR *path,const WCHAR *options) {
    issue_at(*options ? L"Repair Windows Installer files from the verified MSI" : L"Install the verified MSI",path,0);
    WCHAR program[MAX_PATH],command[2048]=L"";
    UINT len=GetSystemDirectoryW(program,MAX_PATH);
    if (!len || len>=MAX_PATH-14) return ERROR_BAD_PATHNAME;
    wcscat(program,L"\\msiexec.exe");
    if (!fish_quote(command,2048,program)) return ERROR_INVALID_PARAMETER;
    wcscat(command,L" /i ");
    if (!fish_quote(command,2048,path)) return ERROR_INVALID_PARAMETER;
    wcscat(command,L" /qn /norestart");
    append_msi_log(command,2048);
    wcscat(command,L" MSIRESTARTMANAGERCONTROL=Disable ");
    wcscat(command,options);
    wcscat(command,system_wide_mode ? L" ALLUSERS=1 MSIINSTALLPERUSER=\"\" INSTALLDIR=" : L" ALLUSERS=2 MSIINSTALLPERUSER=1 INSTALLDIR=");
    if (!fish_quote(command,2048,destination)) return ERROR_INVALID_PARAMETER;
    STARTUPINFOW si={.cb=sizeof(si)}; PROCESS_INFORMATION pi;
    if (!CreateProcessW(program,command,NULL,NULL,FALSE,CREATE_NO_WINDOW,NULL,NULL,&si,&pi)) return GetLastError();
    CloseHandle(pi.hThread);
    DWORD wait=WaitForSingleObject(pi.hProcess,5*60*1000),result=ERROR_TIMEOUT;
    if (wait==WAIT_OBJECT_0 && !GetExitCodeProcess(pi.hProcess,&result)) result=GetLastError();
    if (wait==WAIT_FAILED) result=GetLastError();
    CloseHandle(pi.hProcess);
    setup_log(L"Windows Installer returned %lu for %ls%ls%ls",(unsigned long)result,path,*options ? L" with " : L"",options);
    return result;
}
static DWORD installer_wait=5000;
/* Another installation holds Windows Installer for a while. Wait for it; do not hand that back to the user. */
typedef DWORD (*PackageRunner)(const WCHAR *,const WCHAR *);
static DWORD when_free(PackageRunner run,const WCHAR *path,const WCHAR *options) {
    for (int attempt=0;;attempt++) {
        DWORD result=run(path,options);
        if (result!=ERROR_INSTALL_ALREADY_RUNNING || attempt>=60) return result;
        if (window) PostMessageW(window,PHASE,3,0);
        Sleep(installer_wait);
    }
}
static DWORD run_package(const WCHAR *path,const WCHAR *options) { return when_free(launch_package,path,options); }
static DWORD transact(PackageRunner run,const WCHAR *source,BOOL same,const WCHAR *legacy,BOOL recache_first) {
    /* 'a' also replaces a corrupt launcher configuration with the same version
       or a newer timestamp; 'v' recaches from this verified MSI, not old TEMP. */
    DWORD result=recache_first ? ERROR_INSTALL_SOURCE_ABSENT : run(source,same ? L"REINSTALL=ALL REINSTALLMODE=vamus" : L"");
    if (result==ERROR_INSTALL_SOURCE_ABSENT && legacy && *legacy && !same) {
        result=run(legacy,L"REINSTALL=ALL REINSTALLMODE=vomus");
        if (!result || result==ERROR_SUCCESS_REBOOT_REQUIRED) {
            /* A file of the older Fish was in use while its installer was restored. That is no reason to stop
               halfway: the new version goes on, and the restart Windows wants is reported with the result. */
            BOOL restart=result!=ERROR_SUCCESS;
            result=run(source,L"");
            if (!result && restart) result=ERROR_SUCCESS_REBOOT_REQUIRED;
        }
    }
    return result;
}
/* Whether Windows has a file inside the folder queued to be replaced or deleted at the next restart. The list
   is pairs of names, and an empty second name means delete, so it is walked by length, not to the first blank. */
static BOOL pending_names(const WCHAR *list,size_t chars,const WCHAR *folder) {
    size_t n=wcslen(folder);
    for (size_t i=0;i<chars;) {
        const WCHAR *name=list+i; size_t length=wcsnlen(name,chars-i);
        i+=length+1;
        while (*name==L'!' || *name==L'*') name++;
        if (!wcsncmp(name,L"\\??\\",4)) name+=4;
        if (!_wcsnicmp(name,folder,n) && name[n]==L'\\') return TRUE;
    }
    return FALSE;
}
static BOOL pending_inside(const WCHAR *folder) {
    static const WCHAR *values[]={L"PendingFileRenameOperations",L"PendingFileRenameOperations2"};
    for (int v=0;v<2;v++) {
        DWORD bytes=0;
        if (RegGetValueW(HKEY_LOCAL_MACHINE,L"SYSTEM\\CurrentControlSet\\Control\\Session Manager",values[v],RRF_RT_REG_MULTI_SZ,NULL,NULL,&bytes) || bytes<4) continue;
        WCHAR *list=HeapAlloc(GetProcessHeap(),HEAP_ZERO_MEMORY,bytes+4);
        if (!list) return TRUE;
        BOOL waiting=RegGetValueW(HKEY_LOCAL_MACHINE,L"SYSTEM\\CurrentControlSet\\Control\\Session Manager",values[v],RRF_RT_REG_MULTI_SZ,NULL,list,&bytes)
            || pending_names(list,bytes/sizeof(WCHAR),folder);
        HeapFree(GetProcessHeap(),0,list);
        if (waiting) return TRUE;
    }
    return FALSE;
}
/* Windows Installer asks for a restart when it could not replace a file that was in use. Setup closes Fish
   before it starts, so that is rare, and when every file Fish starts from is already the new one and nothing
   in its folder is waiting for a restart, there is nothing to restart for. */
static DWORD settle_restart(DWORD result,BOOL intact,BOOL waiting) {
    if (result!=ERROR_SUCCESS_REBOOT_REQUIRED || !intact || waiting) return result;
    setup_log(L"Windows Installer asked for a restart, but no Fish file is waiting for one; none is needed");
    return ERROR_SUCCESS;
}
/* A setup fetched to stand in for a damaged one must hold Fish, and this version of it. */
static BOOL fish_package(const WCHAR *msi) {
    MSIHANDLE db=0; WCHAR version[32],upgrade[40];
    BOOL valid=!MsiOpenDatabaseW(msi,MSIDBOPEN_READONLY,&db) && inventory_property(db,L"ProductVersion",version,32)
        && !wcscmp(version,FISH_VERSION) && inventory_property(db,L"UpgradeCode",upgrade,40) && !_wcsicmp(upgrade,FISH_UPGRADE);
    if (db) MsiCloseHandle(db);
    return valid;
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
/* A file that was written a moment ago is often still open in a scanner or in Explorer. That passes. */
static BOOL held_briefly(DWORD error) {
    return error==ERROR_SHARING_VIOLATION || error==ERROR_LOCK_VIOLATION || error==ERROR_ACCESS_DENIED;
}
static BOOL delete_settled(const WCHAR *file) {
    for (int attempt=0;;attempt++) {
        if (DeleteFileW(file)) return TRUE;
        if (attempt==5 || !held_briefly(GetLastError())) return FALSE;
        Sleep(150*(attempt+1));
    }
}
static BOOL move_settled(const WCHAR *from,const WCHAR *to) {
    for (int attempt=0;;attempt++) {
        if (MoveFileExW(from,to,0)) return TRUE;
        DWORD error=GetLastError();
        if (attempt==5 || !held_briefly(error)) { SetLastError(error); return FALSE; }
        Sleep(150*(attempt+1));
    }
}
/* An existing Fish.lnk never stops setup. A shortcut left by an earlier Fish whose program is gone is
   replaced; anything else with that name is kept under another name, never deleted. */
static BOOL shortcut_ready(const WCHAR *file,const WCHAR *target) {
    WCHAR value[MAX_PATH]=L"",arguments[MAX_PATH]=L"",aside[MAX_PATH];
    DWORD attr=GetFileAttributesW(file);
    if (attr==INVALID_FILE_ATTRIBUTES) {
        DWORD err=GetLastError();
        if (err==ERROR_FILE_NOT_FOUND || err==ERROR_PATH_NOT_FOUND) return TRUE;
        issue_at(L"Read existing shortcut",file,err); return FALSE;
    }
    if (!(attr&(FILE_ATTRIBUTE_DIRECTORY|FILE_ATTRIBUTE_REPARSE_POINT))) {
        IShellLinkW *link=NULL; IPersistFile *persist=NULL;
        BOOL loaded=SUCCEEDED(CoCreateInstance(&CLSID_ShellLink,NULL,CLSCTX_INPROC_SERVER,&IID_IShellLinkW,(void **)&link))
            && SUCCEEDED(IShellLinkW_QueryInterface(link,&IID_IPersistFile,(void **)&persist))
            && SUCCEEDED(IPersistFile_Load(persist,file,STGM_READ))
            && IShellLinkW_GetPath(link,value,MAX_PATH,NULL,SLGP_RAWPATH)==S_OK
            && SUCCEEDED(IShellLinkW_GetArguments(link,arguments,MAX_PATH));
        if (persist) IPersistFile_Release(persist);
        if (link) IShellLinkW_Release(link);
        if (loaded && !_wcsicmp(value,target) && !*arguments) return TRUE;
        const WCHAR *name=loaded ? wcsrchr(value,L'\\') : NULL;
        if (name && !_wcsicmp(name+1,L"Fish.exe") && GetFileAttributesW(value)==INVALID_FILE_ATTRIBUTES) {
            issue_at(L"Replace a shortcut to a Fish that is no longer there",file,0);
            if (delete_settled(file)) return TRUE;
        }
    }
    size_t stem=wcslen(file);
    if (stem<5 || stem+24>=MAX_PATH) { issue_at(L"Check existing shortcut",file,ERROR_FILENAME_EXCED_RANGE); return FALSE; }
    stem-=4;
    for (int n=1;n<100;n++) {
        if (n==1) swprintf(aside,MAX_PATH,L"%.*ls (before setup).lnk",(int)stem,file);
        else swprintf(aside,MAX_PATH,L"%.*ls (before setup %d).lnk",(int)stem,file,n);
        issue_at(L"Keep an existing shortcut under another name",aside,0);
        if (move_settled(file,aside)) return TRUE;
        DWORD err=GetLastError();
        if (err!=ERROR_ALREADY_EXISTS && err!=ERROR_FILE_EXISTS) { issue_at(L"Keep an existing shortcut under another name",file,err); return FALSE; }
    }
    issue_at(L"Keep an existing shortcut under another name",file,ERROR_ALREADY_EXISTS); return FALSE;
}
static BOOL shortcut_available(const GUID *folder_id,const WCHAR *relative,const WCHAR *target) {
    PWSTR folder=NULL; WCHAR file[MAX_PATH];
    if (FAILED(SHGetKnownFolderPath(folder_id,0,NULL,&folder))) return FALSE;
    BOOL valid=wcslen(folder)+wcslen(relative)<MAX_PATH;
    if (valid) swprintf(file,MAX_PATH,L"%ls%ls",folder,relative);
    CoTaskMemFree(folder);
    return valid && shortcut_ready(file,target);
}
#include "fish-setup-fetch.h"
static DWORD run_msi(void) {
    WCHAR self[MAX_PATH],cache[MAX_PATH],source[MAX_PATH],legacy[MAX_PATH]=L"",cur[39],prev[39]=L"",target[MAX_PATH];
    WCHAR *walk=HeapAlloc(GetProcessHeap(),0,32768*sizeof(WCHAR));
    if (!walk) return ERROR_OUTOFMEMORY;
    HANDLE input=INVALID_HANDLE_VALUE,hold=INVALID_HANDLE_VALUE,old=INVALID_HANDLE_VALUE,guard=INVALID_HANDLE_VALUE;
    HANDLE original=INVALID_HANDLE_VALUE;
    PriorImage prior={.product=prev,.attempted=TRUE,.same_version=TRUE};
    PWSTR base=NULL; DWORD result=ERROR_BAD_PATHNAME;
    BOOL recache_first=FALSE,quarantined=FALSE,recursive=FALSE,fetched=FALSE;
    Registration registration;
    ZeroMemory(&registration,sizeof(registration));
    issue_at(L"Validate install destination",destination,0);
    if ((result=local_path_error(destination))) goto done;
    result=ERROR_BAD_PATHNAME;
    if (wcslen(destination)>MAX_PATH-30) goto done;
    if (FAILED(SHGetKnownFolderPath(system_wide_mode ? &FOLDERID_ProgramFiles : &FOLDERID_LocalAppData,
            0,NULL,&base)) || wcslen(base)>MAX_PATH-135) goto done;
    if (system_wide_mode && (_wcsnicmp(destination,base,wcslen(base)) || destination[wcslen(base)]!=L'\\')) goto done;
    if (system_wide_mode && !new_machine_install) {
        issue_at(L"Require an existing all-users Fish installation",destination,0);
        if ((result=check_registered(destination,NULL,&registration))) goto done;
        if (*registration.adopt) { result=follow_registration(&registration); goto done; }
        if (!*registration.previous) { result=ERROR_UNKNOWN_PRODUCT; goto done; }
        result=ERROR_BAD_PATHNAME;
    }
    swprintf(target,MAX_PATH,L"%ls\\Fish.exe",destination);
    issue_at(L"Close Fish",target,0);
    if ((result=stop_running(destination))) goto done;
    result=ERROR_BAD_PATHNAME;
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
    if (input==INVALID_HANDLE_VALUE || !payload(input,&current,&offset)) {
        /* This copy arrived damaged. The published one is fetched and checked in its place; when this copy
           can still say which MSI it was built around, only that very MSI is accepted. */
        Footer own; ULONGLONG own_offset;
        BOOL named=input!=INVALID_HANDLE_VALUE && payload_footer(input,&own,&own_offset);
        if (input!=INVALID_HANDLE_VALUE) CloseHandle(input);
        issue_at(L"Download a complete copy of this setup, because this one is damaged",cache,0);
        input=fetched_setup(FISH_VERSION,cache,&current,&offset,&result);
        if (input==INVALID_HANDLE_VALUE || (named && (own.length!=current.length || memcmp(own.hash,current.hash,32)))) {
            issue_at(L"Read embedded verified MSI",NULL,ERROR_CRC);
            result=ERROR_CRC; goto done;
        }
        fetched=TRUE;
    }
    issue_at(L"Cache the verified MSI",cache,0);
    result=stage_source(input,offset,&current,cache,L"Fish-" FISH_VERSION L".msi",source,&hold);
    if (result) goto done;
    issue_at(L"Read package identity",source,0);
    if ((result=package_product(source,cur))) goto done;
    if (fetched && !fish_package(source)) { result=ERROR_CRC; goto done; }
    issue_at(L"Match Windows Installer registration",destination,0);
    if ((result=check_registered(destination,cur,&registration))) goto done;
    if (*registration.adopt) { result=follow_registration(&registration); goto done; }
    wcscpy(prev,registration.previous);
    if (system_wide_mode && !*prev && !new_machine_install) { result=ERROR_UNKNOWN_PRODUCT; goto done; }
    if (!_wcsicmp(prev,RELEASED_PRODUCT) && !legacy_root_matches(destination,L"0.10.4") && !legacy_root_align(destination,L"0.10.4")) {
        issue_at(L"Correct the folder the older Fish recorded for itself",destination,ERROR_BAD_CONFIGURATION);
        result=ERROR_BAD_CONFIGURATION; goto done;
    }
    if (*prev) registered_inventory(&prior,destination);
    if (!_wcsicmp(prev,RELEASED_PRODUCT)) {
        /* Setup does not carry the 0.10.4 installer. The published one, put beside this setup, serves without
           a download; without it, that installer is fetched only if Windows turns out to have lost its own. */
        WCHAR folder[MAX_PATH]; ULONGLONG at;
        wcscpy(folder,self); *wcsrchr(folder,L'\\')=0;
        HANDLE published=released_beside(folder,&at);
        if (published!=INVALID_HANDLE_VALUE) {
            issue_at(L"Cache the original Fish 0.10.4 MSI",cache,0);
            result=stage_source(published,at,&released_msi,cache,L"Fish-0.10.4.msi",legacy,&old);
            CloseHandle(published);
            if (result) goto done;
            released_inventory(&prior,legacy);
        }
    }
    wcscpy(walk,destination);
    BOOL already_quarantined=*quarantine_path!=0;
    result=prepare_image(walk,&prior,!_wcsicmp(prev,cur));
    recursive=*prev && ((_wcsicmp(prev,cur) && (!prior.db || prior.recursive)) || registration.several);
    close_inventory(&prior);
    if (result) goto done;
    quarantined=!already_quarantined && *quarantine_path;
    if (recursive && (result=shelter_data(destination))) goto done;
    for (int i=0;i<registration.other_count;i++) {
        /* Windows Installer removes a second installation as part of this one. Its programs are closed first,
           and settings kept inside its folder are moved out of the way and put back afterwards. */
        issue_at(L"Close Fish in a second installation",registration.others[i],0);
        if ((result=stop_running(registration.others[i]))) goto done;
        issue_at(L"Keep the settings in a second installation safe",registration.others[i],0);
        if ((result=shelter_data(registration.others[i]))) {
            if (result==ERROR_DIR_NOT_EMPTY) result=ERROR_BAD_CONFIGURATION;
            issue_at(L"Keep the settings in a second installation safe",registration.others[i],result);
            goto done;
        }
    }
    if (*legacy) {
        WCHAR dir[MAX_PATH]; wcscpy(dir,legacy); *wcsrchr(dir,L'\\')=0;
        result=MsiSourceListAddSourceExW(prev,NULL,system_wide_mode ? MSIINSTALLCONTEXT_MACHINE : MSIINSTALLCONTEXT_USERUNMANAGED,
                MSICODE_PRODUCT|MSISOURCETYPE_NETWORK,dir,1);
        recache_first=result!=ERROR_SUCCESS || missing_local_package(prev);
    }
    if (window) PostMessageW(window,PHASE,1,0);
    result=transact(run_package,source,!_wcsicmp(prev,cur),legacy,recache_first);
    if (result==ERROR_INSTALL_SOURCE_ABSENT && *prev && _wcsicmp(prev,cur)) {
        /* Windows has lost the installer of the Fish it must remove first, and this setup does not carry it. */
        WCHAR version[32]=L"",restored[MAX_PATH]; DWORD chars=32;
        if (!MsiGetProductInfoW(prev,INSTALLPROPERTY_VERSIONSTRING,version,&chars)
                && !fetch_original(prev,version,cache,restored,&original)) {
            WCHAR dir[MAX_PATH]; wcscpy(dir,restored); *wcsrchr(dir,L'\\')=0;
            MsiSourceListAddSourceExW(prev,NULL,system_wide_mode ? MSIINSTALLCONTEXT_MACHINE : MSIINSTALLCONTEXT_USERUNMANAGED,
                MSICODE_PRODUCT|MSISOURCETYPE_NETWORK,dir,1);
            if (window) PostMessageW(window,PHASE,1,0);
            result=transact(run_package,source,FALSE,restored,TRUE);
        } else {
            if (!_wcsicmp(prev,RELEASED_PRODUCT))
                setup_log(L"Without a download: put the published Fish-0.10.4-setup.exe in the folder this setup is run from, and run setup again");
            issue_at(L"Find the installer of the Fish being replaced",destination,ERROR_INSTALL_SOURCE_ABSENT);
            result=ERROR_INSTALL_SOURCE_ABSENT;
        }
    }
    if (result==ERROR_SUCCESS_REBOOT_REQUIRED) result=settle_restart(result,startup_intact(destination),pending_inside(destination));
    if (result==ERROR_SUCCESS) {
        if (window) PostMessageW(window,PHASE,2,0);
        if (!startup_intact(destination)) {
            issue_at(L"Verify the installed launcher, config and runtime",destination,0);
            result=ERROR_PRODUCT_VERSION;
        }
    }
done:
    return_data();
    if (*quarantine_path && (result==ERROR_SUCCESS || result==ERROR_SUCCESS_REBOOT_REQUIRED)) {
        /* The new copy is verified, so the previous files are no longer needed. What cannot be
           deleted right now is simply left behind; it is not the user's problem to solve. */
        issue_at(L"Remove the previous Fish files",quarantine_path,0);
        purge_tree(quarantine_path);
        *quarantine_path=0;
    }
    if (quarantined && result && result!=ERROR_TIMEOUT && result!=ERROR_SUCCESS_REBOOT_REQUIRED
            && result!=ERROR_PRODUCT_VERSION && MsiQueryProductStateW(cur)!=INSTALLSTATE_DEFAULT) {
        DWORD restore=restore_quarantine(destination,quarantine_path);
        if (restore) issue_at(L"Restore the original folder; both copies were kept",quarantine_path,restore);
    }
    if (base) CoTaskMemFree(base);
    if (original!=INVALID_HANDLE_VALUE) CloseHandle(original);
    if (old!=INVALID_HANDLE_VALUE) CloseHandle(old);
    if (hold!=INVALID_HANDLE_VALUE) CloseHandle(hold);
    if (input!=INVALID_HANDLE_VALUE) CloseHandle(input);
    if (guard!=INVALID_HANDLE_VALUE) CloseHandle(guard);
    close_inventory(&prior);
    HeapFree(GetProcessHeap(),0,walk); return result;
}
