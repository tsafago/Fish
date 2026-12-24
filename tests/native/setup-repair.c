/* This executable never calls msiexec or looks at installation registrations.
   The runner boundary is injected; staging / hashing / image checks are real. */
#include "../../src/native/fish-setup.c"
#define REQUIRE(test) do { if (!(test)) { fwprintf(stderr,L"Repair fixture failed at line %d (Win32 %lu)\n",__LINE__,GetLastError()); return 1; } } while (0)
static int calls;
static DWORD sequence[3];
static WCHAR args_seen[3][64];
static DWORD fixture_run(const WCHAR *path,const WCHAR *args) {
    if (!*path || calls>=3 || wcslen(args)>=64) return ERROR_INVALID_PARAMETER;
    wcscpy(args_seen[calls],args); return sequence[calls++];
}
static int exclude_same_or_newer(const WCHAR *msi,const WCHAR *root,const WCHAR *product) {
    MSIHANDLE db=0; WCHAR package[39],future[MAX_PATH];
    REQUIRE(!MsiOpenDatabaseW(msi,MSIDBOPEN_READONLY,&db) && inventory_package_code(db,package));
    MsiCloseHandle(db);
    PriorImage prior={.product=product,.attempted=TRUE};
    REQUIRE(!open_inventory(&prior,msi,package,FISH_VERSION));
    swprintf(future,MAX_PATH,L"%ls\\newer-inventory.msi",root);
    REQUIRE(CopyFileW(msi,future,TRUE) && !MsiOpenDatabaseW(future,MSIDBOPEN_TRANSACT,&db));
    MSIHANDLE view=inventory_query(db,L"UPDATE `Property` SET `Value`='255.255.65535' WHERE `Property`='ProductVersion'",NULL);
    REQUIRE(view);
    MsiCloseHandle(view);
    REQUIRE(!MsiDatabaseCommit(db));
    MsiCloseHandle(db);
    REQUIRE(!open_inventory(&prior,future,package,L"255.255.65535") && DeleteFileW(future));
    return 0;
}
static int older_inventory(const WCHAR *msi,const WCHAR *root,const WCHAR *junction,const WCHAR *version) {
    WCHAR product[39],package[39],tree[32768],file[MAX_PATH],wrong[MAX_PATH],original[MAX_PATH];
    MSIHANDLE db=0;
    REQUIRE(!package_product(msi,product) && !MsiOpenDatabaseW(msi,MSIDBOPEN_READONLY,&db));
    REQUIRE(inventory_package_code(db,package));
    MsiCloseHandle(db);
    PriorImage prior={.product=product,.attempted=TRUE},mismatch={.product=RELEASED_PRODUCT,.attempted=TRUE};
    REQUIRE(!open_inventory(&mismatch,msi,package,version));
    REQUIRE(!open_inventory(&prior,msi,RELEASED_PRODUCT,version));
    REQUIRE(!open_inventory(&prior,msi,package,FISH_VERSION));
    REQUIRE(open_inventory(&prior,msi,package,version));
    wcscpy(tree,root);
    REQUIRE(!directory_owned(tree,wcslen(root),LEGACY,NULL));
    REQUIRE(directory_owned(tree,wcslen(root),LEGACY,&prior));
    REQUIRE(transact(fixture_run,L"synthetic-target.msi",FALSE,L"",FALSE)==0 && calls==1 && !*args_seen[0]);
    swprintf(file,MAX_PATH,L"%ls\\app\\source\\src\\fish\\ui\\SavedLayoutsDialog.java",root);
    swprintf(wrong,MAX_PATH,L"%ls\\app\\source\\src\\fish\\SavedLayoutsDialog.java",root);
    REQUIRE(MoveFileW(file,wrong));
    REQUIRE(!directory_owned(tree,wcslen(root),LEGACY,&prior) && problem_code==ERROR_DIR_NOT_EMPTY);
    REQUIRE(MoveFileW(wrong,file));
    swprintf(wrong,MAX_PATH,L"%ls\\app\\source\\src\\fish\\ui\\personal.txt",root);
    REQUIRE(CopyFileW(file,wrong,TRUE));
    REQUIRE(!directory_owned(tree,wcslen(root),LEGACY,&prior) && GetFileAttributesW(wrong)!=INVALID_FILE_ATTRIBUTES);
    REQUIRE(DeleteFileW(wrong));
    REQUIRE(CreateHardLinkW(wrong,file,NULL));
    wcscpy(tree,file);
    REQUIRE(!retired_file(&prior,tree,wcslen(root)));
    REQUIRE(DeleteFileW(wrong));
    wcscpy(tree,root);
    swprintf(original,MAX_PATH,L"%ls.saved",root);
    REQUIRE(MoveFileW(file,original) && MoveFileW(junction,file));
    BOOL accepted=directory_owned(tree,wcslen(root),LEGACY,&prior);
    DWORD link_code=problem_code;
    REQUIRE(MoveFileW(file,junction) && MoveFileW(original,file));
    REQUIRE(!accepted && link_code==ERROR_REPARSE_POINT_ENCOUNTERED);
    HANDLE f=CreateFileW(file,GENERIC_READ|GENERIC_WRITE,0,NULL,OPEN_EXISTING,0,NULL);
    BYTE old; DWORD count;
    REQUIRE(f!=INVALID_HANDLE_VALUE && ReadFile(f,&old,1,&count,NULL) && count==1);
    BYTE changed=old^1;
    REQUIRE(SetFilePointer(f,0,NULL,FILE_BEGIN)==0 && WriteFile(f,&changed,1,&count,NULL) && count==1);
    CloseHandle(f);
    REQUIRE(!directory_owned(tree,wcslen(root),LEGACY,&prior) && GetFileAttributesW(file)!=INVALID_FILE_ATTRIBUTES);
    close_inventory(&prior);
    wprintf(L"Fish %ls: exact prior MSI files permit one direct target transaction; altered, foreign, misplaced and linked files reject.\n",version);
    return 0;
}
static int modern_servicing(const WCHAR *msi,const WCHAR *image,const WCHAR *link) {
    WCHAR product[39],package[39],version[32],extra[MAX_PATH],launcher[MAX_PATH],config[MAX_PATH],walk[32768];
    MSIHANDLE db=0;
    REQUIRE(!package_product(msi,product) && !MsiOpenDatabaseW(msi,MSIDBOPEN_READONLY,&db));
    REQUIRE(inventory_package_code(db,package) && inventory_property(db,L"ProductVersion",version,ARRAYSIZE(version)));
    MsiCloseHandle(db);
    PriorImage prior={.product=product,.attempted=TRUE,.same_version=TRUE};
    REQUIRE(open_inventory(&prior,msi,package,version) && !prior.recursive);
    REQUIRE(swprintf(extra,MAX_PATH,L"%ls\\app\\local-notes.txt",image)>0);
    HANDLE file=CreateFileW(extra,GENERIC_WRITE,0,NULL,CREATE_NEW,0,NULL);
    REQUIRE(file!=INVALID_HANDLE_VALUE);
    DWORD written;
    REQUIRE(WriteFile(file,"keep",4,&written,NULL) && written==4);
    CloseHandle(file);
    /* Fish 0.10.9 treated a different product code as recursive, regardless of the prior MSI. */
    wcscpy(walk,image);
    REQUIRE(!directory_owned(walk,wcslen(walk),LEGACY,&prior) && problem_code==ERROR_DIR_NOT_EMPTY && !wcscmp(problem_path,extra));
    REQUIRE(prepare_image(walk,&prior,FALSE)==ERROR_SUCCESS && !*quarantine_path && startup_intact(image));
    REQUIRE(GetFileAttributesW(extra)!=INVALID_FILE_ATTRIBUTES);
    REQUIRE(swprintf(launcher,MAX_PATH,L"%ls\\Fish.exe",image)>0);
    file=CreateFileW(launcher,GENERIC_READ,FILE_SHARE_READ,NULL,OPEN_EXISTING,0,NULL);
    REQUIRE(file!=INVALID_HANDLE_VALUE && prepare_image(walk,&prior,FALSE)==ERROR_SHARING_VIOLATION && !wcscmp(problem_path,launcher));
    CloseHandle(file);
    REQUIRE(!prepare_image(walk,&prior,FALSE) && !*quarantine_path);
    /* A link where Fish needs a file is still found by the check, but no longer stops setup: the
       previous folder is set aside whole, and nothing behind the link is entered. */
    REQUIRE(DeleteFileW(extra) && MoveFileW(link,extra));
    wcscpy(walk,image);
    REQUIRE(!directory_owned(walk,wcslen(walk),CURRENT,&prior) && problem_code==ERROR_REPARSE_POINT_ENCOUNTERED && !wcscmp(problem_path,extra));
    REQUIRE(!prepare_image(walk,&prior,FALSE) && *quarantine_path && GetFileAttributesW(image)==INVALID_FILE_ATTRIBUTES);
    REQUIRE(!restore_quarantine(image,quarantine_path) && !*quarantine_path);
    REQUIRE(MoveFileW(extra,link));
    /* Settings Fish keeps inside the folder stay where they are; only what is in the way goes. */
    REQUIRE(swprintf(config,MAX_PATH,L"%ls\\userdata",image)>0 && CreateDirectoryW(config,NULL));
    REQUIRE(MoveFileW(launcher,extra) && CreateDirectoryW(launcher,NULL));
    wcscpy(data_directory,config);
    REQUIRE(!prepare_image(walk,&prior,FALSE) && !*quarantine_path && GetFileAttributesW(config)!=INVALID_FILE_ATTRIBUTES
        && GetFileAttributesW(launcher)==INVALID_FILE_ATTRIBUTES && GetFileAttributesW(extra)!=INVALID_FILE_ATTRIBUTES);
    *data_directory=0;
    REQUIRE(RemoveDirectoryW(config) && CreateDirectoryW(launcher,NULL));
    REQUIRE(!prepare_image(walk,&prior,FALSE) && *quarantine_path && GetFileAttributesW(image)==INVALID_FILE_ATTRIBUTES);
    WCHAR saved[MAX_PATH]; wcscpy(saved,quarantine_path);
    REQUIRE(!restore_quarantine(image,quarantine_path));
    REQUIRE(RemoveDirectoryW(launcher) && MoveFileW(extra,launcher) && startup_intact(image));
    /* A stale prior backup is not deleted or reused by the next attempt. */
    REQUIRE(CreateDirectoryW(saved,NULL));
    REQUIRE(!prepare_image(walk,&prior,FALSE) && GetFileAttributesW(saved)!=INVALID_FILE_ATTRIBUTES);
    REQUIRE(RemoveDirectoryW(saved));
    close_inventory(&prior);
    wprintf(L"Fish %ls: reproduced the published non-empty guard; verified direct preflight, preservation, locks, automatic handling of links and path conflicts, and settings kept in place.\n",version);
    return 0;
}
static BOOL put(const WCHAR *folder,const WCHAR *name,const char *text) {
    WCHAR path[MAX_PATH];
    if (swprintf(path,MAX_PATH,L"%ls\\%ls",folder,name)<0) return FALSE;
    WCHAR *cut=wcsrchr(path,L'\\'); *cut=0;
    int made=SHCreateDirectoryExW(NULL,path,NULL); *cut=L'\\';
    if (made!=ERROR_SUCCESS && made!=ERROR_ALREADY_EXISTS && made!=ERROR_FILE_EXISTS) return FALSE;
    HANDLE f=CreateFileW(path,GENERIC_WRITE,0,NULL,CREATE_NEW,0,NULL);
    DWORD written=0;
    BOOL ok=f!=INVALID_HANDLE_VALUE && WriteFile(f,text,(DWORD)strlen(text),&written,NULL);
    if (f!=INVALID_HANDLE_VALUE) CloseHandle(f);
    return ok;
}
static BOOL there(const WCHAR *folder,const WCHAR *name) {
    WCHAR path[MAX_PATH]; swprintf(path,MAX_PATH,L"%ls\\%ls",folder,name);
    return GetFileAttributesW(path)!=INVALID_FILE_ATTRIBUTES;
}
static BOOL shortcut(const WCHAR *file,const WCHAR *target,const WCHAR *arguments) {
    IShellLinkW *link=NULL; IPersistFile *persist=NULL;
    BOOL ok=SUCCEEDED(CoCreateInstance(&CLSID_ShellLink,NULL,CLSCTX_INPROC_SERVER,&IID_IShellLinkW,(void **)&link))
        && SUCCEEDED(IShellLinkW_SetPath(link,target)) && SUCCEEDED(IShellLinkW_SetArguments(link,arguments))
        && SUCCEEDED(IShellLinkW_QueryInterface(link,&IID_IPersistFile,(void **)&persist))
        && SUCCEEDED(IPersistFile_Save(persist,file,TRUE));
    if (persist) IPersistFile_Release(persist);
    if (link) IShellLinkW_Release(link);
    return ok;
}
static HANDLE start_waiting(const WCHAR *program) {
    WCHAR command[MAX_PATH+16]; swprintf(command,MAX_PATH+16,L"\"%ls\" --wait",program);
    STARTUPINFOW si={.cb=sizeof(si)}; PROCESS_INFORMATION pi;
    if (!CreateProcessW(program,command,NULL,NULL,FALSE,CREATE_NO_WINDOW,NULL,NULL,&si,&pi)) return NULL;
    CloseHandle(pi.hThread); return pi.hProcess;
}
static int attempts;
static DWORD outcomes[4];
static DWORD scripted(void) { return outcomes[attempts++]; }
/* What setup now settles by itself. */
static int automatic_repairs(const WCHAR *fixture) {
    WCHAR root[MAX_PATH],dir[MAX_PATH],other[MAX_PATH],walk[32768],none[39]=L"",command[3*MAX_PATH];
    PriorImage fresh={.product=none,.attempted=TRUE};
    swprintf(root,MAX_PATH,L"%ls\\automatic",fixture);
    REQUIRE(CreateDirectoryW(root,NULL));

    /* Leftovers go, however deep, read-only or linked; a link is unlinked and never entered. */
    swprintf(dir,MAX_PATH,L"%ls\\leftover",root);
    REQUIRE(put(dir,L"Fish.exe","old") && put(dir,L"app\\Fish.jar","old") && put(dir,L"runtime\\a\\b\\c\\d\\deep.bin","old")
        && put(dir,L"read-only.txt","old") && put(dir,L"portable\\workspace.xml","<workspace/>") && put(dir,L"portable\\keys\\map.txt","mine"));
    swprintf(other,MAX_PATH,L"%ls\\read-only.txt",dir);
    REQUIRE(SetFileAttributesW(other,FILE_ATTRIBUTE_READONLY));
    swprintf(other,MAX_PATH,L"%ls\\runtime\\linked",dir);
    REQUIRE(put(root,L"outside\\keep.txt","mine"));
    swprintf(command,3*MAX_PATH,L"mklink /J \"%ls\" \"%ls\\outside\" >nul",other,root);
    REQUIRE(!_wsystem(command) && there(dir,L"runtime\\linked\\keep.txt"));
    REQUIRE(holds_settings(dir) && !purge_tree(dir));
    REQUIRE(there(root,L"outside\\keep.txt") && !there(dir,L"Fish.exe") && !there(dir,L"app") && !there(dir,L"runtime")
        && !there(dir,L"read-only.txt"));
    /* Fish settings found inside are never part of what is cleared, whether or not setup was told about them. */
    REQUIRE(there(dir,L"portable\\workspace.xml") && there(dir,L"portable\\keys\\map.txt"));
    REQUIRE(purge_tree(L"C:")==ERROR_BAD_PATHNAME && purge_tree(L"relative\\folder")==ERROR_BAD_PATHNAME);

    /* A folder left by an earlier Fish, with no registration: set aside, and removed once the new copy is verified. */
    swprintf(dir,MAX_PATH,L"%ls\\earlier",root);
    REQUIRE(put(dir,L"Fish.exe","old") && put(dir,L"app\\Fish.jar","old") && put(dir,L"notes from 2019.txt","old"));
    wcscpy(walk,dir); *quarantine_path=0;
    REQUIRE(!prepare_image(walk,&fresh,FALSE) && *quarantine_path && GetFileAttributesW(dir)==INVALID_FILE_ATTRIBUTES);
    REQUIRE(!purge_tree(quarantine_path) && GetFileAttributesW(quarantine_path)==INVALID_FILE_ATTRIBUTES);
    *quarantine_path=0;

    /* The same folder with Fish settings inside: cleared where it stands, settings left alone. */
    REQUIRE(put(dir,L"Fish.exe","old") && put(dir,L"app\\Fish.jar","old") && put(dir,L"data\\workspace.xml","<workspace/>"));
    wcscpy(walk,dir);
    REQUIRE(!prepare_image(walk,&fresh,FALSE) && !*quarantine_path && !there(dir,L"Fish.exe") && !there(dir,L"app")
        && there(dir,L"data\\workspace.xml"));
    wcscpy(walk,dir);
    REQUIRE(directory_owned(walk,wcslen(walk),FRESH,NULL));

    /* Fish's standard location is Fish's, whatever is in it. */
    swprintf(dir,MAX_PATH,L"%ls\\standard",root);
    REQUIRE(put(dir,L"anything.bin","x") && put(dir,L"sub\\more.bin","x"));
    wcscpy(walk,dir);
    REQUIRE(prepare_image(walk,&fresh,FALSE)==ERROR_DIR_NOT_EMPTY && !*quarantine_path && there(dir,L"anything.bin"));
    wcscpy(user_default_dest,dir); wcscpy(walk,dir);
    REQUIRE(!prepare_image(walk,&fresh,FALSE) && *quarantine_path && GetFileAttributesW(dir)==INVALID_FILE_ATTRIBUTES);
    REQUIRE(!purge_tree(quarantine_path));
    *quarantine_path=0; *user_default_dest=0;

    /* Somebody else's folder is never cleared. Setup installs in a new folder inside it instead. */
    swprintf(dir,MAX_PATH,L"%ls\\Documents",root);
    REQUIRE(put(dir,L"thesis.docx","mine") && put(dir,L"photos\\one.jpg","mine"));
    wcscpy(walk,dir);
    REQUIRE(prepare_image(walk,&fresh,FALSE)==ERROR_DIR_NOT_EMPTY && !*quarantine_path && there(dir,L"thesis.docx") && there(dir,L"photos\\one.jpg"));
    wcscpy(destination,dir); retry_pause=1;
    attempts=0; outcomes[0]=ERROR_DIR_NOT_EMPTY; outcomes[1]=ERROR_SUCCESS;
    swprintf(other,MAX_PATH,L"%ls\\Fish",dir);
    REQUIRE(!install_resolved(scripted) && attempts==2 && !wcscmp(destination,other) && there(dir,L"thesis.docx"));
    /* A passing failure is tried again without a word; a lasting one is reported after that. */
    attempts=0; outcomes[0]=ERROR_INSTALL_FAILURE; outcomes[1]=ERROR_SHARING_VIOLATION; outcomes[2]=ERROR_SUCCESS;
    REQUIRE(!install_resolved(scripted) && attempts==3);
    attempts=0; outcomes[0]=outcomes[1]=outcomes[2]=ERROR_INSTALL_FAILURE;
    REQUIRE(install_resolved(scripted)==ERROR_INSTALL_FAILURE && attempts==3);
    attempts=0; outcomes[0]=ERROR_INSTALL_USEREXIT;
    REQUIRE(install_resolved(scripted)==ERROR_INSTALL_USEREXIT && attempts==1);

    /* Another installation in progress is waited out. */
    installer_wait=1; calls=0; sequence[0]=sequence[1]=ERROR_INSTALL_ALREADY_RUNNING; sequence[2]=ERROR_SUCCESS;
    REQUIRE(!when_free(fixture_run,L"synthetic.msi",L"") && calls==3);

    /* A running Fish is closed by setup. Another program in the same folder is not. */
    WCHAR self[MAX_PATH];
    swprintf(dir,MAX_PATH,L"%ls\\running",root);
    REQUIRE(CreateDirectoryW(dir,NULL) && GetModuleFileNameW(NULL,self,MAX_PATH));
    swprintf(walk,MAX_PATH,L"%ls\\Fish.exe",dir); swprintf(other,MAX_PATH,L"%ls\\another-tool.exe",dir);
    REQUIRE(CopyFileW(self,walk,TRUE) && CopyFileW(self,other,TRUE));
    HANDLE fish=start_waiting(walk),tool=start_waiting(other);
    REQUIRE(fish && tool);
    close_grace=300; exit_grace=5000;
    DWORD stopped=stop_running(dir);
    BOOL fish_ended=WaitForSingleObject(fish,0)==WAIT_OBJECT_0,tool_alive=WaitForSingleObject(tool,0)==WAIT_TIMEOUT;
    TerminateProcess(tool,0); WaitForSingleObject(tool,5000); TerminateProcess(fish,0);
    CloseHandle(fish); CloseHandle(tool);
    REQUIRE(!stopped && fish_ended && tool_alive);
    REQUIRE(!stop_running(dir));

    /* An existing Fish shortcut never stops setup. */
    WCHAR lnk[MAX_PATH],aside[MAX_PATH],target[MAX_PATH],gone[MAX_PATH];
    REQUIRE(SUCCEEDED(CoInitializeEx(NULL,COINIT_APARTMENTTHREADED)));
    swprintf(dir,MAX_PATH,L"%ls\\shortcuts",root);
    REQUIRE(CreateDirectoryW(dir,NULL));
    swprintf(lnk,MAX_PATH,L"%ls\\Fish.lnk",dir); swprintf(aside,MAX_PATH,L"%ls\\Fish (before setup).lnk",dir);
    swprintf(target,MAX_PATH,L"%ls\\running\\Fish.exe",root); swprintf(gone,MAX_PATH,L"%ls\\removed\\Fish.exe",root);
    REQUIRE(shortcut_ready(lnk,target));
    REQUIRE(shortcut(lnk,target,L"") && shortcut_ready(lnk,target) && there(dir,L"Fish.lnk") && !there(dir,L"Fish (before setup).lnk"));
    REQUIRE(shortcut(lnk,gone,L"") && shortcut_ready(lnk,target) && !there(dir,L"Fish.lnk") && !there(dir,L"Fish (before setup).lnk"));
    REQUIRE(shortcut(lnk,other,L"") && shortcut_ready(lnk,target) && !there(dir,L"Fish.lnk") && there(dir,L"Fish (before setup).lnk"));
    REQUIRE(shortcut(lnk,target,L"--layout 1") && shortcut_ready(lnk,target) && !there(dir,L"Fish.lnk") && there(dir,L"Fish (before setup 2).lnk"));
    CoUninitialize();

    swprintf(dir,MAX_PATH,L"%ls\\no such folder",root);
    REQUIRE(vacant(dir) && CreateDirectoryW(dir,NULL) && vacant(dir) && put(dir,L"x","x") && !vacant(dir));
    wprintf(L"Verified automatic repairs: leftovers cleared without following links, Fish settings kept, foreign folders left alone, "
        L"retries and waiting, closing a running Fish only, and existing shortcuts.\n");
    return 0;
}
static FishRecord on_record(const WCHAR *product,const WCHAR *location,const WCHAR *version,BOOL machine,BOOL empty) {
    FishRecord r; ZeroMemory(&r,sizeof(r));
    wcscpy(r.product,product); wcscpy(r.version,version); r.machine=machine; r.empty=empty;
    if (location) { wcscpy(r.location,location); r.located=TRUE; }
    return r;
}
static Request asked(const WCHAR *line) {
    WCHAR command[400]; int count=0; Request request;
    swprintf(command,400,L"setup.exe %ls",line);
    LPWSTR *args=CommandLineToArgvW(command,&count);
    offline_mode=FALSE;
    parse_request(count,args,&request);
    LocalFree(args); return request;
}
/* What a rollout relies on and no Windows Installer is needed to check: which installation setup follows,
   when a restart is really needed, the switches, the log, and a signed copy of setup. */
static int rollout(const WCHAR *fixture,const WCHAR *setup) {
    const WCHAR *A=L"C:\\Apps\\Fish",*B=L"D:\\Old\\Fish",*CUR=L"{11111111-1111-1111-1111-111111111111}",
        *P1=L"{22222222-2222-2222-2222-222222222222}",*P2=L"{33333333-3333-3333-3333-333333333333}";
    Registration found; FishRecord r[6];
    resolve_records(r,0,A,FALSE,CUR,&found);
    REQUIRE(!found.result && !*found.previous && !*found.adopt && !found.other_count && !found.several);
    r[0]=on_record(P1,A,L"0.10.9",FALSE,FALSE);
    resolve_records(r,1,A,FALSE,CUR,&found);
    REQUIRE(!found.result && !wcscmp(found.previous,P1) && !*found.adopt && !found.other_count && !found.several);
    /* Installed somewhere other than the folder asked for: setup goes there, where it once stopped. */
    resolve_records(r,1,B,FALSE,CUR,&found);
    REQUIRE(!found.result && !wcscmp(found.previous,P1) && !wcscmp(found.adopt,A) && !found.other_count);
    /* A record whose folder is gone is left for Windows Installer to drop... */
    r[0]=on_record(P1,A,L"0.10.9",FALSE,TRUE);
    resolve_records(r,1,B,FALSE,CUR,&found);
    REQUIRE(!found.result && !*found.previous && !*found.adopt);
    /* ...unless it is this very package, which Windows Installer would repair where it is registered. */
    r[0]=on_record(CUR,A,L"0.11.0",FALSE,TRUE);
    resolve_records(r,1,B,FALSE,CUR,&found);
    REQUIRE(!found.result && !wcscmp(found.previous,CUR) && !wcscmp(found.adopt,A));
    /* Two records for one folder: the newer is the one replaced, and the folder is treated as one that is deleted whole. */
    r[0]=on_record(P1,A,L"0.10.2",FALSE,FALSE); r[1]=on_record(P2,A,L"0.10.9",FALSE,FALSE);
    resolve_records(r,2,A,FALSE,CUR,&found);
    REQUIRE(!found.result && !wcscmp(found.previous,P2) && found.several && !*found.adopt && !found.other_count);
    /* One in the folder asked for and one elsewhere: the second is replaced along with the first. */
    r[1]=on_record(P2,B,L"0.10.9",FALSE,FALSE);
    resolve_records(r,2,A,FALSE,CUR,&found);
    REQUIRE(!found.result && !wcscmp(found.previous,P1) && !*found.adopt && found.other_count==1 && !wcscmp(found.others[0],B) && !found.several);
    /* Neither is in the folder asked for: the newer one is followed. */
    resolve_records(r,2,L"E:\\New",FALSE,CUR,&found);
    REQUIRE(!found.result && !wcscmp(found.previous,P2) && !wcscmp(found.adopt,B) && found.other_count==1 && !wcscmp(found.others[0],A));
    /* An installation for all users is no concern of one for this account, unless it owns the folder. */
    r[0]=on_record(P1,B,L"0.10.9",TRUE,FALSE);
    resolve_records(r,1,A,FALSE,CUR,&found);
    REQUIRE(!found.result && !*found.previous && !*found.adopt);
    resolve_records(r,1,B,FALSE,CUR,&found);
    REQUIRE(found.result==ERROR_BAD_PATHNAME && unsuitable_folder(found.result));
    resolve_records(r,1,B,TRUE,CUR,&found);
    REQUIRE(!found.result && !wcscmp(found.previous,P1) && !*found.adopt);
    /* A record that does not say where it is does not stop setup; the folder is protected as for the oldest Fish. */
    r[0]=on_record(P1,NULL,L"0.10.2",FALSE,FALSE);
    resolve_records(r,1,A,FALSE,CUR,&found);
    REQUIRE(!found.result && found.several && !*found.previous);
    r[1]=on_record(P2,A,L"0.10.9",FALSE,FALSE);
    resolve_records(r,2,A,FALSE,CUR,&found);
    REQUIRE(!found.result && found.several && !wcscmp(found.previous,P2));
    /* More installations than can be protected at once is the one thing left to a person. */
    r[0]=on_record(P1,A,L"0.10.9",FALSE,FALSE);
    r[1]=on_record(P2,L"D:\\One",L"0.10.1",FALSE,FALSE); r[2]=on_record(P2,L"D:\\Two",L"0.10.1",FALSE,FALSE);
    r[3]=on_record(P2,L"D:\\Three",L"0.10.1",FALSE,FALSE); r[4]=on_record(P2,L"D:\\Three",L"0.10.1",FALSE,FALSE);
    resolve_records(r,5,A,FALSE,CUR,&found);
    REQUIRE(!found.result && found.other_count==3);
    r[4]=on_record(P2,L"D:\\Four",L"0.10.1",FALSE,FALSE);
    resolve_records(r,5,A,FALSE,CUR,&found);
    REQUIRE(found.result==ERROR_BAD_CONFIGURATION);

    /* A restart is asked of nobody when every file is in place and nothing in the folder waits for one. */
    static const WCHAR waiting[]=L"\\??\\C:\\Windows\\Temp\\a.tmp\0\0!\\??\\C:\\Apps\\Fish\\runtime\\bin\\java.dll\0\\??\\C:\\Apps\\Fish\\x\0";
    static const WCHAR elsewhere[]=L"\\??\\C:\\Apps\\Fishing\\a.dll\0\0\\??\\C:\\Apps\\Fish.old\0\0";
    REQUIRE(pending_names(waiting,ARRAYSIZE(waiting),A) && !pending_names(elsewhere,ARRAYSIZE(elsewhere),A) && !pending_names(L"",1,A));
    REQUIRE(settle_restart(ERROR_SUCCESS_REBOOT_REQUIRED,TRUE,FALSE)==ERROR_SUCCESS
        && settle_restart(ERROR_SUCCESS_REBOOT_REQUIRED,TRUE,TRUE)==ERROR_SUCCESS_REBOOT_REQUIRED
        && settle_restart(ERROR_SUCCESS_REBOOT_REQUIRED,FALSE,FALSE)==ERROR_SUCCESS_REBOOT_REQUIRED
        && settle_restart(ERROR_INSTALL_FAILURE,TRUE,FALSE)==ERROR_INSTALL_FAILURE && !settle_restart(ERROR_SUCCESS,FALSE,TRUE));

    Request request=asked(L"/quiet /allusers /dir \"C:\\Program Files\\Fish\\\\\" /log=C:\\Logs\\fish.log /offline /open");
    REQUIRE(!request.invalid && request.quiet && request.all_users && request.open && offline_mode && !request.uninstall
        && !wcscmp(request.dir,L"C:\\Program Files\\Fish") && !wcscmp(request.log,L"C:\\Logs\\fish.log"));
    request=asked(L"--silent --dir:D:\\Fish -plan");
    REQUIRE(!request.invalid && request.quiet && request.plan && !wcscmp(request.dir,L"D:\\Fish") && !offline_mode);
    request=asked(L"/uninstall /q");
    REQUIRE(!request.invalid && request.uninstall && request.quiet);
    REQUIRE(asked(L"/quiet /unknown").invalid && asked(L"/dir").invalid && asked(L"/uninstall /allusers").invalid
        && asked(L"stray").invalid && asked(L"/directory C:\\x").invalid && asked(L"/?").help);
    offline_mode=FALSE;
    REQUIRE(release_version(L"0.10.9") && release_version(L"1.0.0") && !release_version(L"0.10") && !release_version(L"0.10.9/../x")
        && !release_version(L"") && !release_version(L"0..1.2") && !release_version(L".1.2.3") && !release_version(L"1.2.3."));

    /* The log: one dated line per step, a previous run kept once, and never written through a link someone planted. */
    WCHAR log[MAX_PATH],kept[MAX_PATH],planted[MAX_PATH],text[4000]; char bytes[4000]; DWORD got;
    swprintf(log,MAX_PATH,L"%ls\\Fish-setup.log",fixture); swprintf(kept,MAX_PATH,L"%ls\\Fish-setup.previous.log",fixture);
    open_log(log,FALSE,FALSE);
    REQUIRE(log_file!=INVALID_HANDLE_VALUE && !wcscmp(log_path,log) && wcsstr(msi_log_path,L"\\Fish-setup-msi.log"));
    issue_at(L"Close Fish",L"C:\\Apps\\Fish\\Fish.exe",0);
    issue_at(L"Check folder contents",L"C:\\Apps\\Fish\\name\u202E.txt",ERROR_ACCESS_DENIED);
    CloseHandle(log_file); log_file=INVALID_HANDLE_VALUE;
    HANDLE read=CreateFileW(log,GENERIC_READ,FILE_SHARE_READ,NULL,OPEN_EXISTING,0,NULL);
    REQUIRE(read!=INVALID_HANDLE_VALUE && ReadFile(read,bytes,sizeof(bytes)-1,&got,NULL)); CloseHandle(read);
    bytes[got]=0; MultiByteToWideChar(CP_UTF8,0,bytes,-1,text,4000);
    REQUIRE(iswdigit(text[0]) && text[4]==L'-' && text[10]==L' ' && wcsstr(text,L" Close Fish: C:\\Apps\\Fish\\Fish.exe\r\n")
        && wcsstr(text,L" Check folder contents: C:\\Apps\\Fish\\name?.txt (Windows code 5)\r\n"));
    open_log(log,FALSE,FALSE);
    REQUIRE(log_file!=INVALID_HANDLE_VALUE && GetFileAttributesW(kept)!=INVALID_FILE_ATTRIBUTES);
    CloseHandle(log_file); log_file=INVALID_HANDLE_VALUE;
    swprintf(planted,MAX_PATH,L"%ls\\somebody-elses.txt",fixture);
    REQUIRE(CreateHardLinkW(planted,log,NULL));
    open_log(log,FALSE,TRUE);
    REQUIRE(log_file==INVALID_HANDLE_VALUE && !*log_path && !*msi_log_path);
    REQUIRE(DeleteFileW(planted) && DeleteFileW(log) && DeleteFileW(kept));

    /* A setup that was signed after it was built still finds its MSI: the certificate table comes after the footer. */
    if (wcscmp(setup,L"-")) {
        HANDLE signed_setup=CreateFileW(setup,GENERIC_READ,FILE_SHARE_READ,NULL,OPEN_EXISTING,0,NULL);
        Footer id; ULONGLONG at,end; LARGE_INTEGER size;
        REQUIRE(signed_setup!=INVALID_HANDLE_VALUE && GetFileSizeEx(signed_setup,&size) && payload_end(signed_setup,&end)
            && end<(ULONGLONG)size.QuadPart && payload(signed_setup,&id,&at) && at+id.length+sizeof(id)<=end);
        CloseHandle(signed_setup);
    }
    wprintf(L"Verified which installation setup follows, restarts that are not needed, the switches, the log%ls.\n",wcscmp(setup,L"-") ? L" and a signed setup" : L"");
    return 0;
}
int wmain(int argc,WCHAR **argv) {
    if (argc==4 && !wcscmp(argv[1],L"--rollout")) return rollout(argv[2],argv[3]);
    if (argc==2 && !wcscmp(argv[1],L"--wait")) { Sleep(120000); return 0; }
    if (argc==6 && !wcscmp(argv[1],L"--inventory")) return older_inventory(argv[2],argv[3],argv[4],argv[5]);
    if (argc==5 && !wcscmp(argv[1],L"--servicing")) return modern_servicing(argv[2],argv[3],argv[4]);
    REQUIRE(argc==5 || argc==6);
    WCHAR diagnostic[2000];
    issue_at(L"Check the installation folder",L"C:\\Fish\\name\u202E.txt",ERROR_ACCESS_DENIED);
    setup_result=ERROR_INSTALL_FAILURE;
    details_text(diagnostic);
    REQUIRE(wcsstr(diagnostic,L"C:\\Fish\\name?.txt") && wcsstr(diagnostic,L"Windows code: 5")
        && wcsstr(diagnostic,L"Original setup result: 1603") && local_path_error(argv[4])==ERROR_REPARSE_POINT_ENCOUNTERED);
    WCHAR *setup=argv[1],*fixture=argv[2],*image=argv[3],msi[MAX_PATH],legacy[MAX_PATH],product[39];
    HANDLE input=CreateFileW(setup,GENERIC_READ,FILE_SHARE_READ,NULL,OPEN_EXISTING,0,NULL),hold=INVALID_HANDLE_VALUE;
    REQUIRE(input!=INVALID_HANDLE_VALUE);
    Footer id; ULONGLONG pos;
    REQUIRE(payload(input,&id,&pos));
    REQUIRE(!stage_source(input,pos,&id,fixture,L"Fish-" FISH_VERSION L".msi",msi,&hold));
    REQUIRE(!package_product(msi,product) && _wcsicmp(product,RELEASED_PRODUCT));
    CloseHandle(hold);
    /* Simulate an interrupted write and a truncated previous source. */
    WCHAR scratch[MAX_PATH],blocked[MAX_PATH];
    wcscpy(blocked,msi); wcscpy(scratch,msi); wcscpy(wcsrchr(scratch,L'\\')+1,L"staging.tmp");
    REQUIRE(CreateDirectoryW(scratch,NULL) && DeleteFileW(blocked) && CreateDirectoryW(blocked,NULL));
    REQUIRE(!stage_source(input,pos,&id,fixture,L"Fish-" FISH_VERSION L".msi",msi,&hold)); CloseHandle(hold);
    REQUIRE(wcscmp(blocked,msi) && RemoveDirectoryW(blocked) && RemoveDirectoryW(scratch));
    REQUIRE(!exclude_same_or_newer(msi,fixture,product));
    /* Setup carries its own MSI and no copy of the published 0.10.4 package. */
    BYTE before[32];
    REQUIRE(pos<released_msi.length || !fish_hash(input,pos-released_msi.length,released_msi.length,before)
        || memcmp(before,released_msi.hash,32));
    CloseHandle(input);
    /* A file named like the published 0.10.4 installer is used only when it holds the published package. */
    WCHAR beside[MAX_PATH],named[MAX_PATH]; ULONGLONG at=0;
    swprintf(beside,MAX_PATH,L"%ls\\beside",fixture); swprintf(named,MAX_PATH,L"%ls\\Fish-0.10.4-setup.exe",beside);
    REQUIRE(CreateDirectoryW(beside,NULL) && released_beside(beside,&at)==INVALID_HANDLE_VALUE);
    REQUIRE(CopyFileW(setup,named,TRUE) && released_beside(beside,&at)==INVALID_HANDLE_VALUE && DeleteFileW(named));
    REQUIRE(CreateDirectoryW(named,NULL) && released_beside(beside,&at)==INVALID_HANDLE_VALUE && RemoveDirectoryW(named));
    wcscpy(legacy,L"C:\\not-staged\\Fish-0.10.4.msi");
    if (argc==6) {
        REQUIRE(CopyFileW(argv[5],named,TRUE));
        HANDLE published=released_beside(beside,&at);
        REQUIRE(published!=INVALID_HANDLE_VALUE);
        REQUIRE(!stage_source(published,at,&released_msi,fixture,L"Fish-0.10.4.msi",legacy,&hold));
        CloseHandle(published); CloseHandle(hold);
        REQUIRE(!package_product(legacy,product) && !_wcsicmp(product,RELEASED_PRODUCT));
        /* One changed byte inside the package, and the copy is no longer the published installer. */
        HANDLE damaged=CreateFileW(named,GENERIC_READ|GENERIC_WRITE,0,NULL,OPEN_EXISTING,0,NULL);
        LARGE_INTEGER spot; BYTE value; DWORD moved;
        spot.QuadPart=(LONGLONG)(at+released_msi.length/2);
        REQUIRE(damaged!=INVALID_HANDLE_VALUE && SetFilePointerEx(damaged,spot,NULL,FILE_BEGIN) && ReadFile(damaged,&value,1,&moved,NULL) && moved==1);
        value^=0x40;
        REQUIRE(SetFilePointerEx(damaged,spot,NULL,FILE_BEGIN) && WriteFile(damaged,&value,1,&moved,NULL) && moved==1);
        CloseHandle(damaged);
        REQUIRE(released_beside(beside,&at)==INVALID_HANDLE_VALUE && DeleteFileW(named));
    }
    REQUIRE(RemoveDirectoryW(beside));
    REQUIRE(startup_intact(image));
    WCHAR cfg[MAX_PATH],backup[MAX_PATH]; swprintf(cfg,MAX_PATH,L"%ls\\app\\Fish.cfg",image);
    swprintf(backup,MAX_PATH,L"%ls\\config.backup",fixture);
    REQUIRE(MoveFileW(cfg,backup) && !startup_intact(image));
    REQUIRE(transact(fixture_run,msi,TRUE,L"",FALSE)==0 && calls==1 && wcsstr(args_seen[0],L"vamus"));
    REQUIRE(MoveFileW(backup,cfg) && startup_intact(image));
    calls=0; sequence[0]=ERROR_INSTALL_SOURCE_ABSENT; sequence[1]=0; sequence[2]=0;
    REQUIRE(!transact(fixture_run,msi,FALSE,legacy,FALSE) && calls==3 && !*args_seen[0] && wcsstr(args_seen[1],L"vomus") && !*args_seen[2]);
    calls=0; sequence[0]=ERROR_INSTALL_SOURCE_ABSENT;
    REQUIRE(transact(fixture_run,msi,FALSE,legacy,TRUE)==ERROR_INSTALL_SOURCE_ABSENT && calls==1 && wcsstr(args_seen[0],L"vomus"));
    /* A restart wanted while the older installer is restored no longer stops the update halfway. */
    calls=0; sequence[0]=ERROR_SUCCESS_REBOOT_REQUIRED; sequence[1]=0;
    REQUIRE(transact(fixture_run,msi,FALSE,legacy,TRUE)==ERROR_SUCCESS_REBOOT_REQUIRED && calls==2 && wcsstr(args_seen[0],L"vomus") && !*args_seen[1]);
    calls=0; sequence[0]=ERROR_SUCCESS_REBOOT_REQUIRED; sequence[1]=ERROR_INSTALL_FAILURE;
    REQUIRE(transact(fixture_run,msi,FALSE,legacy,TRUE)==ERROR_INSTALL_FAILURE && calls==2);
    calls=0; sequence[0]=ERROR_INSTALL_ALREADY_RUNNING;
    REQUIRE(transact(fixture_run,msi,FALSE,legacy,FALSE)==ERROR_INSTALL_ALREADY_RUNNING && calls==1 && startup_intact(image));
    WCHAR tree[32768],foreign[MAX_PATH]; wcscpy(tree,image);
    REQUIRE(directory_owned(tree,wcslen(tree),LEGACY,NULL) && !directory_owned(tree,wcslen(tree),FRESH,NULL));
    swprintf(foreign,MAX_PATH,L"%ls\\app\\personal.txt",image);
    HANDLE f=CreateFileW(foreign,GENERIC_WRITE,0,NULL,CREATE_NEW,0,NULL);
    REQUIRE(f!=INVALID_HANDLE_VALUE); CloseHandle(f);
    REQUIRE(!directory_owned(tree,wcslen(tree),LEGACY,NULL) && directory_owned(tree,wcslen(tree),CURRENT,NULL) && GetFileAttributesW(foreign)!=INVALID_FILE_ATTRIBUTES);
    WCHAR original[MAX_PATH],saved[MAX_PATH]=L"";
    swprintf(original,MAX_PATH,L"%ls\\Fish",fixture);
    REQUIRE(!partial_fish(original) && !partial_fish(image));
    REQUIRE(MoveFileW(image,original));
    swprintf(cfg,MAX_PATH,L"%ls\\app\\Fish.cfg",original);
    REQUIRE(DeleteFileW(cfg) && partial_fish(original));
    HANDLE locked=CreateFileW(original,GENERIC_READ,FILE_SHARE_READ|FILE_SHARE_WRITE,NULL,OPEN_EXISTING,
        FILE_FLAG_BACKUP_SEMANTICS,NULL);
    REQUIRE(locked!=INVALID_HANDLE_VALUE);
    DWORD lock_error=quarantine_folder(original,saved);
    CloseHandle(locked);
    REQUIRE((lock_error==ERROR_SHARING_VIOLATION || lock_error==ERROR_ACCESS_DENIED) && !*saved && partial_fish(original));
    WCHAR link[MAX_PATH]; swprintf(link,MAX_PATH,L"%ls\\app\\linked",original);
    REQUIRE(MoveFileW(argv[4],link));
    wcscpy(tree,original);
    BOOL accepted=directory_owned(tree,wcslen(tree),QUARANTINE,NULL);
    REQUIRE(RemoveDirectoryW(link));
    REQUIRE(!accepted && problem_code==ERROR_REPARSE_POINT_ENCOUNTERED && !wcscmp(problem_path,link));
    REQUIRE(!quarantine_folder(original,saved) && *saved && GetFileAttributesW(original)==INVALID_FILE_ATTRIBUTES);
    REQUIRE(CreateDirectoryW(original,NULL));
    swprintf(foreign,MAX_PATH,L"%ls\\foreign.txt",original);
    f=CreateFileW(foreign,GENERIC_WRITE,0,NULL,CREATE_NEW,0,NULL);
    REQUIRE(f!=INVALID_HANDLE_VALUE); CloseHandle(f);
    REQUIRE(restore_quarantine(original,saved)==ERROR_DIR_NOT_EMPTY && *saved);
    REQUIRE(DeleteFileW(foreign) && !restore_quarantine(original,saved) && !*saved);
    swprintf(foreign,MAX_PATH,L"%ls\\app\\personal.txt",original);
    REQUIRE(GetFileAttributesW(foreign)!=INVALID_FILE_ATTRIBUTES && partial_fish(original));
    REQUIRE(!quarantine_folder(original,saved) && CreateDirectoryW(original,NULL) && !restore_quarantine(original,saved));
    REQUIRE(GetFileAttributesW(foreign)!=INVALID_FILE_ATTRIBUTES);
    wprintf(L"Verified MSI identities and source recovery, missing config, locked and linked folders, quarantine, rollback and preservation of foreign files.\n");
    return automatic_repairs(fixture);
}
