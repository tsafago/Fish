#include <msidefs.h>

typedef struct {
    const WCHAR *product;
    BOOL attempted;
    BOOL same_version;
    BOOL recursive;
    HANDLE source;
    MSIHANDLE db;
} PriorImage;

static BOOL msi_string(MSIHANDLE record,UINT field,WCHAR *value,DWORD size) {
    return MsiRecordGetStringW(record,field,value,&size)==ERROR_SUCCESS && size!=0;
}
static MSIHANDLE inventory_query(MSIHANDLE db,const WCHAR *sql,const WCHAR *parameter) {
    MSIHANDLE view=0,record=parameter ? MsiCreateRecord(1) : 0;
    if ((parameter && (!record || MsiRecordSetStringW(record,1,parameter))) ||
            MsiDatabaseOpenViewW(db,sql,&view) || MsiViewExecute(view,record)) {
        if (view) MsiCloseHandle(view);
        view=0;
    }
    if (record) MsiCloseHandle(record);
    return view;
}
static BOOL inventory_property(MSIHANDLE db,const WCHAR *name,WCHAR *value,DWORD size) {
    MSIHANDLE view=inventory_query(db,L"SELECT `Value` FROM `Property` WHERE `Property`=?",name),rec=0;
    BOOL ok=view && !MsiViewFetch(view,&rec) && msi_string(rec,1,value,size);
    if (rec) MsiCloseHandle(rec);
    if (view) MsiCloseHandle(view);
    return ok;
}
static BOOL inventory_version(const WCHAR *text,DWORD *version) {
    DWORD parts[3]={0},limits[3]={255,255,65535};
    for (unsigned i=0;i<3;i++) {
        if (*text<L'0' || *text>L'9') return FALSE;
        do {
            parts[i]=parts[i]*10+(*text++-L'0');
            if (parts[i]>limits[i]) return FALSE;
        } while (*text>=L'0' && *text<=L'9');
        if (*text!=(i==2 ? 0 : L'.')) return FALSE;
        text++;
    }
    *version=(parts[0]<<24)|(parts[1]<<16)|parts[2];
    return TRUE;
}
static BOOL inventory_package_code(MSIHANDLE db,WCHAR package[39]) {
    MSIHANDLE summary=0; UINT type=0; DWORD size=39;
    BOOL ok=!MsiGetSummaryInformationW(db,NULL,0,&summary)
        && !MsiSummaryInfoGetPropertyW(summary,PID_REVNUMBER,&type,NULL,NULL,package,&size)
        && type==VT_LPSTR && size==38;
    if (summary) MsiCloseHandle(summary);
    return ok;
}
static BOOL inventory_removal_contract(MSIHANDLE db,const WCHAR *version) {
    MSICONDITION table=MsiDatabaseIsTablePersistentW(db,L"WixRemoveFolderEx");
    if (table!=MSICONDITION_TRUE) return table==MSICONDITION_NONE;
    MSIHANDLE view=inventory_query(db,L"SELECT `Property` FROM `WixRemoveFolderEx`",NULL),rec=0;
    WCHAR property[73],expected[64];
    BOOL ok=view && !MsiViewFetch(view,&rec) && msi_string(rec,1,property,ARRAYSIZE(property)) && !wcscmp(property,LEGACY_REMOVE_ROOT);
    if (rec) {MsiCloseHandle(rec); rec=0;}
    if (ok) ok=MsiViewFetch(view,&rec)==ERROR_NO_MORE_ITEMS;
    if (rec) MsiCloseHandle(rec);
    if (view) MsiCloseHandle(view);
    if (!ok) return FALSE;
    view=inventory_query(db,L"SELECT `RegLocator`.`Root`,`RegLocator`.`Key`,`RegLocator`.`Name`,`RegLocator`.`Type` "
        L"FROM `AppSearch`,`RegLocator` WHERE `AppSearch`.`Signature_`=`RegLocator`.`Signature_` AND `AppSearch`.`Property`=?",property);
    if (!view) return FALSE;
    legacy_root_key(expected,version);
    UINT err; unsigned roots=0;
    while (!(err=MsiViewFetch(view,&rec))) {
        WCHAR key[64],name[73]; int root=MsiRecordGetInteger(rec,1);
        /* RegLocator Type = raw value (2) in the 64-bit registry view (16). */
        ok=(root==1 || root==2) && !(roots&(1u<<root)) && MsiRecordGetInteger(rec,4)==18
            && msi_string(rec,2,key,ARRAYSIZE(key)) && !_wcsicmp(key,expected)
            && msi_string(rec,3,name,ARRAYSIZE(name)) && !_wcsicmp(name,LEGACY_REMOVE_ROOT);
        MsiCloseHandle(rec);
        if (!ok) break;
        roots|=1u<<root;
    }
    MsiCloseHandle(view);
    return err==ERROR_NO_MORE_ITEMS && roots!=0;
}
static BOOL no_named_removals(MSIHANDLE db) {
    MSICONDITION table=MsiDatabaseIsTablePersistentW(db,L"RemoveFile");
    if (table!=MSICONDITION_TRUE) return table==MSICONDITION_NONE;
    MSIHANDLE view=inventory_query(db,L"SELECT `FileName` FROM `RemoveFile`",NULL),rec=0;
    if (!view) return FALSE;
    UINT result; BOOL safe=TRUE;
    while (!(result=MsiViewFetch(view,&rec))) {
        safe=MsiRecordIsNull(rec,1);
        MsiCloseHandle(rec);
        if (!safe) break;
    }
    MsiCloseHandle(view);
    return safe && result==ERROR_NO_MORE_ITEMS;
}
static void close_inventory(PriorImage *prior) {
    if (prior->db) MsiCloseHandle(prior->db);
    if (prior->source) CloseHandle(prior->source);
    prior->db=0; prior->source=NULL;
    prior->recursive=FALSE;
}
static BOOL open_inventory(PriorImage *prior,const WCHAR *path,const WCHAR *package,const WCHAR *registered_version) {
    if (!safe_local_path(path)) return FALSE;
    HANDLE file=CreateFileW(path,GENERIC_READ,FILE_SHARE_READ,NULL,OPEN_EXISTING,FILE_FLAG_OPEN_REPARSE_POINT,NULL);
    if (file==INVALID_HANDLE_VALUE) return FALSE;
    prior->source=file;
    BY_HANDLE_FILE_INFORMATION info;
    WCHAR code[39],upgrades[39],version[32]; DWORD previous,current;
    if (GetFileInformationByHandle(file,&info) && !(info.dwFileAttributes&(FILE_ATTRIBUTE_DIRECTORY|FILE_ATTRIBUTE_REPARSE_POINT))
            && !MsiOpenDatabaseW(path,MSIDBOPEN_READONLY,&prior->db)
            && inventory_property(prior->db,L"ProductCode",code,ARRAYSIZE(code)) && !_wcsicmp(code,prior->product)
            && inventory_property(prior->db,L"UpgradeCode",upgrades,ARRAYSIZE(upgrades)) && !_wcsicmp(upgrades,FISH_UPGRADE)
            && inventory_package_code(prior->db,code) && !_wcsicmp(code,package)
            && inventory_property(prior->db,L"ProductVersion",version,ARRAYSIZE(version)) && !wcscmp(version,registered_version)
            && inventory_version(version,&previous) && inventory_version(FISH_VERSION,&current)
            && (previous<current || (previous==current && prior->same_version))
            && inventory_removal_contract(prior->db,version)) {
        prior->recursive=MsiDatabaseIsTablePersistentW(prior->db,L"WixRemoveFolderEx")==MSICONDITION_TRUE;
        if (no_named_removals(prior->db)) return TRUE;
    }
    close_inventory(prior);
    return FALSE;
}
static BOOL registered_inventory(PriorImage *prior,const WCHAR *root) {
    WCHAR location[MAX_PATH],local[MAX_PATH],windows[MAX_PATH],package[39],version[32],assignment[4];
    DWORD l=ARRAYSIZE(location),p=ARRAYSIZE(local),c=ARRAYSIZE(package),v=ARRAYSIZE(version),a=ARRAYSIZE(assignment);
    if (MsiGetProductInfoW(prior->product,INSTALLPROPERTY_INSTALLLOCATION,location,&l) || !l ||
            MsiGetProductInfoW(prior->product,INSTALLPROPERTY_ASSIGNMENTTYPE,assignment,&a) ||
            MsiGetProductInfoW(prior->product,INSTALLPROPERTY_LOCALPACKAGE,local,&p) ||
            MsiGetProductInfoW(prior->product,INSTALLPROPERTY_PACKAGECODE,package,&c) || c!=38 ||
            MsiGetProductInfoW(prior->product,INSTALLPROPERTY_VERSIONSTRING,version,&v) || !v) return FALSE;
    trim_trailing_slash(location);
    if (_wcsicmp(location,root) || wcscmp(assignment,system_wide_mode ? L"1" : L"0")) return FALSE;
    /* Never use a source-list path or user-controlled MSI as ownership evidence. */
    UINT len=GetSystemWindowsDirectoryW(windows,ARRAYSIZE(windows));
    if (!len || len>=MAX_PATH-11) return FALSE;
    wcscat(windows,L"\\Installer\\"); len=(UINT)wcslen(windows);
    if (p<=len+4 || _wcsnicmp(windows,local,len) || wcschr(local+len,L'\\') || _wcsicmp(local+p-4,L".msi")) return FALSE;
    if (open_inventory(prior,local,package,version)) {
        if (!prior->recursive || legacy_root_matches(root,version)) return TRUE;
        close_inventory(prior);
    }
    return FALSE;
}

static const WCHAR *inventory_name(WCHAR *entry,BOOL directory) {
    WCHAR *source=directory ? wcschr(entry,L':') : NULL;
    if (source) *source=0;
    WCHAR *separator=wcschr(entry,L'|');
    const WCHAR *name=separator ? separator+1 : entry;
    size_t length=wcslen(name);
    if (!length || name[length-1]==L'.' || name[length-1]==L' ') return NULL;
    for (const WCHAR *p=name;*p;p++) {
        if (!((*p>=L'A' && *p<=L'Z') || (*p>=L'a' && *p<=L'z') || (*p>=L'0' && *p<=L'9') || wcschr(L"_ .()+-",*p)))
            return NULL;
    }
    return name;
}
/* Resolve only literal target names under INSTALLDIR, never source aliases or other MSI roots. */
static BOOL inventory_directory(MSIHANDLE db,WCHAR id[73],const WCHAR *start,const WCHAR *end) {
    for (unsigned depth=0;depth<32;depth++) {
        if (!wcscmp(id,L"INSTALLDIR")) return end==start;
        if (end==start || end[-1]!=L'\\') return FALSE;
        const WCHAR *segment=--end;
        while (segment>start && segment[-1]!=L'\\') segment--;
        MSIHANDLE view=inventory_query(db,L"SELECT `Directory_Parent`,`DefaultDir` FROM `Directory` WHERE `Directory`=?",id),rec=0;
        WCHAR entry[MAX_PATH];
        BOOL ok=view && !MsiViewFetch(view,&rec) && msi_string(rec,1,id,73) && msi_string(rec,2,entry,ARRAYSIZE(entry));
        if (rec) MsiCloseHandle(rec);
        if (view) MsiCloseHandle(view);
        const WCHAR *name=ok ? inventory_name(entry,TRUE) : NULL;
        if (!name || wcslen(name)!=(size_t)(end-segment) || _wcsnicmp(name,segment,end-segment)) return FALSE;
        end=segment;
    }
    return FALSE;
}
static BOOL inventory_file_bytes(const WCHAR *path,MSIHANDLE record) {
    if (!safe_local_path(path)) return FALSE;
    HANDLE f=CreateFileW(path,GENERIC_READ,FILE_SHARE_READ,NULL,OPEN_EXISTING,FILE_FLAG_OPEN_REPARSE_POINT,NULL);
    if (f==INVALID_HANDLE_VALUE) return FALSE;
    BY_HANDLE_FILE_INFORMATION info;
    MSIFILEHASHINFO hash={.dwFileHashInfoSize=sizeof(hash)};
    int size=MsiRecordGetInteger(record,2);
    BOOL ok=size>=0 && GetFileInformationByHandle(f,&info)
        && !(info.dwFileAttributes&(FILE_ATTRIBUTE_DIRECTORY|FILE_ATTRIBUTE_REPARSE_POINT)) && info.nNumberOfLinks==1
        && !info.nFileSizeHigh && info.nFileSizeLow==(DWORD)size && !MsiGetFileHashW(path,0,&hash);
    for (unsigned i=0;ok && i<4;i++) {
        ok=!MsiRecordIsNull(record,4+i) && hash.dwData[i]==(DWORD)MsiRecordGetInteger(record,4+i);
    }
    CloseHandle(f);
    return ok;
}
static BOOL retired_file(PriorImage *prior,WCHAR *path,size_t base) {
    if (wcslen(path)>=MAX_PATH) return FALSE;
    const WCHAR *relative=path+base+1,*leaf=wcsrchr(path+base,L'\\');
    if (!leaf || !leaf[1]) return FALSE;
    if (!prior->attempted) {
        prior->attempted=TRUE;
        WCHAR slash=path[base]; path[base]=0;
        registered_inventory(prior,path);
        path[base]=slash;
    }
    if (!prior->db) return FALSE;
    MSIHANDLE view=inventory_query(prior->db,
        L"SELECT `File`.`FileName`,`File`.`FileSize`,`Component`.`Directory_`,"
        L"`MsiFileHash`.`HashPart1`,`MsiFileHash`.`HashPart2`,`MsiFileHash`.`HashPart3`,`MsiFileHash`.`HashPart4` "
        L"FROM `File`,`Component`,`MsiFileHash` WHERE `File`.`Component_`=`Component`.`Component` "
        L"AND `File`.`File`=`MsiFileHash`.`File_` AND `MsiFileHash`.`Options`=0",NULL);
    BOOL owned=FALSE; unsigned matches=0; MSIHANDLE rec=0; UINT err=ERROR_BAD_CONFIGURATION;
    for (unsigned rows=0;view && rows<8192 && !(err=MsiViewFetch(view,&rec));rows++) {
        WCHAR entry[MAX_PATH],id[73];
        const WCHAR *name=msi_string(rec,1,entry,ARRAYSIZE(entry)) ? inventory_name(entry,FALSE) : NULL;
        if (name && !_wcsicmp(name,leaf+1) && msi_string(rec,3,id,ARRAYSIZE(id))
                && inventory_directory(prior->db,id,relative,leaf+1)) {
            matches++;
            owned=inventory_file_bytes(path,rec);
        }
        MsiCloseHandle(rec);
    }
    if (view) MsiCloseHandle(view);
    return err==ERROR_NO_MORE_ITEMS && matches==1 && owned;
}
