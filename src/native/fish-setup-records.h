/* What Windows Installer has on record for Fish, and what setup does about it. Reading the records and
   deciding are kept apart: the decision needs no Windows Installer and is checked on its own. */
typedef struct {
    WCHAR product[39],location[MAX_PATH],version[32];
    BOOL machine,located,empty;
} FishRecord;
typedef struct {
    DWORD result;
    /* The installation being replaced or repaired, and its folder when that is not the one asked for. */
    WCHAR previous[39],adopt[MAX_PATH];
    /* Installations in other folders, which Windows Installer removes as part of this one. */
    WCHAR others[3][MAX_PATH];
    int other_count;
    /* More than one record claims the folder, or one does not say where it is: treat whatever is replaced
       as an installation that deletes its whole folder. */
    BOOL several;
} Registration;

/* Every Fish also writes down its folder under its own registry key, by version. A record that does not say
   where Fish is installed is looked up there; a note made by another product of the same version is not used. */
static BOOL noted_location(const WCHAR *product,const WCHAR *version,WCHAR location[MAX_PATH]) {
    const HKEY hives[]={HKEY_CURRENT_USER,HKEY_LOCAL_MACHINE};
    WCHAR key[64],code[64];
    if (!*version || wcslen(version)>30) return FALSE;
    legacy_root_key(key,version);
    for (unsigned i=0;i<2;i++) {
        DWORD bytes=sizeof(code);
        if (RegGetValueW(hives[i],key,L"ProductCode",RRF_RT_REG_SZ|RRF_SUBKEY_WOW6464KEY,NULL,code,&bytes)==ERROR_SUCCESS
                && _wcsicmp(code,product)) continue;
        bytes=MAX_PATH*sizeof(WCHAR);
        if (RegGetValueW(hives[i],key,LEGACY_REMOVE_ROOT,RRF_RT_REG_SZ|RRF_SUBKEY_WOW6464KEY,NULL,location,&bytes)==ERROR_SUCCESS
                && wcslen(location)>3 && location[1]==L':') return TRUE;
    }
    *location=0; return FALSE;
}
/* FALSE when Windows Installer cannot say whether the record is for this account or for every account. */
static BOOL describe_record(FishRecord *record) {
    DWORD length=MAX_PATH,size=4,chars=32; WCHAR assignment[4]=L"";
    if (MsiGetProductInfoW(record->product,INSTALLPROPERTY_VERSIONSTRING,record->version,&chars)) *record->version=0;
    record->located=!MsiGetProductInfoW(record->product,INSTALLPROPERTY_INSTALLLOCATION,record->location,&length) && length;
    if (!record->located) record->located=noted_location(record->product,record->version,record->location);
    if (record->located) trim_trailing_slash(record->location); else *record->location=0;
    record->empty=record->located && vacant(record->location);
    if (MsiGetProductInfoW(record->product,INSTALLPROPERTY_ASSIGNMENTTYPE,assignment,&size)) return FALSE;
    record->machine=assignment[0]==L'1';
    return TRUE;
}
static int gather_records(FishRecord records[],int capacity,const WCHAR *current,DWORD *error) {
    int count=0; *error=ERROR_SUCCESS;
    for (DWORD i=0;count<capacity;i++) {
        DWORD e=MsiEnumRelatedProductsW(FISH_UPGRADE,0,i,records[count].product);
        if (e==ERROR_NO_MORE_ITEMS) break;
        if (e) { *error=e; return count; }
        if (!describe_record(&records[count++])) *error=ERROR_BAD_CONFIGURATION;
    }
    /* A half-removed registration may no longer be listed as an earlier Fish. */
    const WCHAR *stray[]={current,RELEASED_PRODUCT};
    for (int s=0;s<2;s++) {
        if (!stray[s] || count>=capacity || MsiQueryProductStateW(stray[s])!=INSTALLSTATE_DEFAULT) continue;
        BOOL listed=FALSE;
        for (int i=0;i<count;i++) listed=listed || !_wcsicmp(records[i].product,stray[s]);
        if (listed) continue;
        wcscpy(records[count].product,stray[s]);
        if (!describe_record(&records[count++])) *error=ERROR_BAD_CONFIGURATION;
    }
    return count;
}
static BOOL newer_record(const FishRecord *candidate,const FishRecord *than) {
    DWORD a=0,b=0;
    return inventory_version(candidate->version,&a) && (!inventory_version(than->version,&b) || a>b);
}
/* Nothing here stops for a person to sort out. One installation is chosen as the one being replaced: the very
   package being installed if it is registered, otherwise one in the folder asked for, otherwise the one that
   exists. Setup follows it to its folder; the rest are replaced along with it. */
static void resolve_records(const FishRecord *records,int count,const WCHAR *dest,BOOL machine,const WCHAR *current,Registration *out) {
    int primary=-1,best=0;
    ZeroMemory(out,sizeof(*out));
    for (int i=0;i<count;i++) {
        const FishRecord *r=&records[i];
        if (r->machine!=machine) {
            /* The folder belongs to an installation of the other kind. This one goes somewhere else. */
            if (r->located && !_wcsicmp(r->location,dest)) { out->result=ERROR_BAD_PATHNAME; return; }
            continue;
        }
        BOOL same=current && !_wcsicmp(r->product,current);
        if (!r->located) { out->several=TRUE; if (same && best<3) { primary=i; best=3; } continue; }
        BOOL here=!_wcsicmp(r->location,dest);
        /* A record of Fish in a folder that is gone has nothing left on disk to act on. Windows Installer
           drops it while installing. */
        if (!here && r->empty && !same) continue;
        int rank=same ? 3 : here ? 2 : 1;
        if (rank>best || (rank==best && newer_record(r,&records[primary]))) { primary=i; best=rank; }
    }
    if (primary<0) return;
    const FishRecord *chosen=&records[primary];
    wcscpy(out->previous,chosen->product);
    if (chosen->located && _wcsicmp(chosen->location,dest)) wcscpy(out->adopt,chosen->location);
    const WCHAR *home=chosen->located ? chosen->location : dest;
    for (int i=0;i<count;i++) {
        const FishRecord *r=&records[i];
        if (i==primary || r->machine!=machine || !r->located) continue;
        if (!_wcsicmp(r->location,home)) { out->several=TRUE; continue; }
        if (r->empty) continue;
        BOOL known=FALSE;
        for (int k=0;k<out->other_count;k++) known=known || !_wcsicmp(out->others[k],r->location);
        if (known) continue;
        if (out->other_count==3) { out->result=ERROR_BAD_CONFIGURATION; return; }
        wcscpy(out->others[out->other_count++],r->location);
    }
}
static DWORD check_registered(const WCHAR *dest,const WCHAR *current,Registration *found) {
    FishRecord records[8]; DWORD error;
    int count=gather_records(records,8,current,&error);
    for (int i=0;i<count;i++) {
        WCHAR noted[MAX_PATH];
        BOOL note=noted_location(records[i].product,records[i].version,noted);
        if (note) trim_trailing_slash(noted);
        setup_log(L"Windows Installer record %ls: Fish %ls, %ls, %ls%ls; Fish's own note of its folder: %ls",records[i].product,
            *records[i].version ? records[i].version : L"(version not recorded)",records[i].machine ? L"all users" : L"this account",
            records[i].located ? records[i].location : L"folder not recorded",records[i].empty ? L" (that folder is gone)" : L"",
            !note ? L"none" : !_wcsicmp(noted,records[i].location) ? L"the same" : noted);
    }
    if (error) { ZeroMemory(found,sizeof(*found)); return found->result=error; }
    resolve_records(records,count,dest,system_wide_mode,current,found);
    if (*found->adopt) setup_log(L"Fish is already installed in %ls; setup follows it there",found->adopt);
    for (int i=0;i<found->other_count;i++) setup_log(L"A second installation in %ls is replaced along with it",found->others[i]);
    return found->result;
}
/* The released 0.10.4 removes, with everything in it, the folder it wrote down when it was installed. When that
   note names another folder, it is corrected to the folder setup has just inspected. */
static BOOL legacy_root_align(const WCHAR *dest,const WCHAR *version) {
    const HKEY hives[]={HKEY_CURRENT_USER,HKEY_LOCAL_MACHINE};
    WCHAR name[64]; legacy_root_key(name,version);
    for (unsigned i=0;i<2;i++) {
        WCHAR stored[MAX_PATH]; DWORD bytes=sizeof(stored); HKEY key;
        LONG result=RegGetValueW(hives[i],name,LEGACY_REMOVE_ROOT,RRF_RT_REG_SZ|RRF_SUBKEY_WOW6464KEY,NULL,stored,&bytes);
        if (result==ERROR_FILE_NOT_FOUND || result==ERROR_PATH_NOT_FOUND) continue;
        if (result!=ERROR_SUCCESS) return FALSE;
        trim_trailing_slash(stored);
        if (!_wcsicmp(stored,dest)) continue;
        issue_at(L"Correct the folder the older Fish recorded for itself",stored,0);
        if (RegOpenKeyExW(hives[i],name,0,KEY_SET_VALUE|KEY_WOW64_64KEY,&key)!=ERROR_SUCCESS) return FALSE;
        result=RegSetValueExW(key,LEGACY_REMOVE_ROOT,0,REG_SZ,(const BYTE *)dest,(DWORD)((wcslen(dest)+1)*sizeof(WCHAR)));
        RegCloseKey(key);
        if (result!=ERROR_SUCCESS) return FALSE;
    }
    return legacy_root_matches(dest,version);
}
