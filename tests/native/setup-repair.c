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
    REQUIRE(DeleteFileW(extra) && MoveFileW(link,extra));
    DWORD blocked=prepare_image(walk,&prior,FALSE);
    REQUIRE(MoveFileW(extra,link));
    REQUIRE(blocked==ERROR_REPARSE_POINT_ENCOUNTERED && !wcscmp(problem_path,extra) && !*quarantine_path);
    REQUIRE(swprintf(config,MAX_PATH,L"%ls\\app\\Fish.cfg",image)>0);
    REQUIRE(MoveFileW(launcher,extra) && CreateDirectoryW(launcher,NULL));
    wcscpy(data_directory,config);
    REQUIRE(prepare_image(walk,&prior,FALSE)==ERROR_DIR_NOT_EMPTY && !*quarantine_path);
    *data_directory=0;
    REQUIRE(!prepare_image(walk,&prior,FALSE) && *quarantine_path && GetFileAttributesW(image)==INVALID_FILE_ATTRIBUTES);
    WCHAR saved[MAX_PATH]; wcscpy(saved,quarantine_path);
    REQUIRE(!restore_quarantine(image,quarantine_path));
    REQUIRE(RemoveDirectoryW(launcher) && MoveFileW(extra,launcher) && startup_intact(image));
    /* A stale prior backup is not deleted or reused by the next attempt. */
    REQUIRE(CreateDirectoryW(saved,NULL));
    REQUIRE(!prepare_image(walk,&prior,FALSE) && GetFileAttributesW(saved)!=INVALID_FILE_ATTRIBUTES);
    REQUIRE(RemoveDirectoryW(saved));
    close_inventory(&prior);
    wprintf(L"Fish %ls: reproduced the published non-empty guard; verified direct preflight, preservation, locks, links, and reversible path conflicts.\n",version);
    return 0;
}
int wmain(int argc,WCHAR **argv) {
    if (argc==6 && !wcscmp(argv[1],L"--inventory")) return older_inventory(argv[2],argv[3],argv[4],argv[5]);
    if (argc==5 && !wcscmp(argv[1],L"--servicing")) return modern_servicing(argv[2],argv[3],argv[4]);
    REQUIRE(argc==5);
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
    REQUIRE(pos>=released_msi.length && !stage_source(input,pos-released_msi.length,&released_msi,fixture,L"Fish-0.10.4.msi",legacy,&hold));
    REQUIRE(!package_product(legacy,product) && !_wcsicmp(product,RELEASED_PRODUCT));
    CloseHandle(hold); CloseHandle(input);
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
    calls=0; sequence[0]=ERROR_SUCCESS_REBOOT_REQUIRED;
    REQUIRE(transact(fixture_run,msi,FALSE,legacy,TRUE)==ERROR_FAIL_REBOOT_REQUIRED && calls==1);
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
    return 0;
}
