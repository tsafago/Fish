/* Setup without its window, for software distribution tools and for anyone who wants an exit code:
   /quiet, /allusers, /dir, /log, /open, /offline, /plan, /uninstall. Nothing here ever asks for
   administrator rights; it uses them when it was started with them and says so (740) when it was not. */
typedef struct {
    BOOL quiet,all_users,uninstall,plan,help,open,invalid;
    WCHAR dir[MAX_PATH],log[MAX_PATH];
} Request;

static size_t switch_prefix(const WCHAR *argument) {
    return *argument==L'/' ? 1 : argument[0]==L'-' && argument[1]==L'-' ? 2 : *argument==L'-' ? 1 : 0;
}
static BOOL switch_named(const WCHAR *argument,const WCHAR *name) {
    size_t skip=switch_prefix(argument);
    return skip && !_wcsicmp(argument+skip,name);
}
/* "/dir=C:\Fish", "/dir:C:\Fish" or "/dir C:\Fish". NULL when the argument is some other switch. */
static const WCHAR *switch_value(LPWSTR *args,int count,int *index,const WCHAR *name,BOOL *missing) {
    const WCHAR *argument=args[*index];
    size_t skip=switch_prefix(argument),length=wcslen(name);
    if (!skip || _wcsnicmp(argument+skip,name,length)) return NULL;
    WCHAR next=argument[skip+length];
    if (next==L'=' || next==L':') return argument+skip+length+1;
    if (next) return NULL;
    if (*index+1>=count) { *missing=TRUE; return L""; }
    return args[++*index];
}
static void parse_request(int count,LPWSTR *args,Request *request) {
    ZeroMemory(request,sizeof(*request));
    for (int i=1;i<count;i++) {
        const WCHAR *a=args[i],*value; BOOL missing=FALSE;
        if (switch_named(a,L"quiet") || switch_named(a,L"q") || switch_named(a,L"silent") || switch_named(a,L"s")) request->quiet=TRUE;
        else if (switch_named(a,L"allusers")) request->all_users=TRUE;
        else if (switch_named(a,L"uninstall")) request->uninstall=TRUE;
        else if (switch_named(a,L"plan")) request->plan=TRUE;
        else if (switch_named(a,L"offline")) offline_mode=TRUE;
        else if (switch_named(a,L"open")) request->open=TRUE;
        else if (switch_named(a,L"noopen") || switch_named(a,L"norestart")) continue;
        else if (switch_named(a,L"?") || switch_named(a,L"h") || switch_named(a,L"help")) request->help=TRUE;
        else if ((value=switch_value(args,count,&i,L"dir",&missing)) || (value=switch_value(args,count,&i,L"log",&missing))) {
            BOOL folder=!_wcsnicmp(a+switch_prefix(a),L"dir",3);
            WCHAR *target=folder ? request->dir : request->log;
            DWORD length=missing || !*value ? 0 : GetFullPathNameW(value,MAX_PATH,target,NULL);
            if (!length || length>=MAX_PATH) { request->invalid=TRUE; return; }
            if (folder) trim_trailing_slash(target);
        } else { request->invalid=TRUE; return; }
    }
    if (request->uninstall && (request->all_users || *request->dir || request->plan || request->open)) request->invalid=TRUE;
}
static const WCHAR usage_text[]=
    L"Fish " FISH_VERSION L" setup\n\n"
    L"Fish-" FISH_VERSION L"-setup.exe [switches]\n\n"
    L"/quiet\t\tNo window and no questions. The exit code is the result.\n"
    L"/allusers\t\tInstall for every account, in Program Files. Needs administrator rights.\n"
    L"/dir \"folder\"\tInstall somewhere other than the standard folder.\n"
    L"/log \"file\"\tWrite the setup log here.\n"
    L"/open\t\tOpen Fish afterwards (with /quiet).\n"
    L"/offline\t\tNever download anything.\n"
    L"/plan\t\tReport what setup would do. Changes nothing.\n"
    L"/uninstall\tRemove Fish. Profiles and settings are kept.\n\n"
    L"Exit codes: 0 done; 3010 done, restart Windows; 740 administrator rights needed; "
    L"1618 another installation is still running; 1639 unknown switch. "
    L"Any other number is the Windows code of the step that failed, and the log names the step.";
static void say(const WCHAR *message,UINT icon) {
    setup_log(L"%ls",message);
    if (!quiet_mode) MessageBoxW(NULL,message,L"Fish setup",MB_OK|icon|MB_SETFOREGROUND);
}
static const WCHAR *account_kind(void) {
    return system_account() ? L"the SYSTEM account" : IsUserAnAdmin() ? L"an administrator" : L"a standard account";
}
static void log_outcome(const WCHAR *what,DWORD result) {
    setup_log(L"%ls finished with code %lu%ls",what,(unsigned long)result,result==ERROR_SUCCESS ? L"" :
        result==ERROR_SUCCESS_REBOOT_REQUIRED ? L" (done; Windows must be restarted to finish)" : L"");
    if (result && result!=ERROR_SUCCESS_REBOOT_REQUIRED)
        setup_log(L"Stopped at: %ls; path %ls; Windows code %lu",problem_step ? problem_step : L"(no step recorded)",
            *problem_path ? problem_path : L"(none)",(unsigned long)(problem_code ? problem_code : result));
    if (*quarantine_path) setup_log(L"The previous files are kept at %ls",quarantine_path);
}
/* Applies /allusers and /dir to an installation that does not exist yet, then opens the log. An installation
   that is already there keeps its folder and its scope. Returns 0 to go on, otherwise the exit code. */
static DWORD apply_request(const Request *request) {
    BOOL service=system_account(),admin=IsUserAnAdmin();
    WCHAR own[MAX_PATH]=L"";
    if (request->all_users && registered_installation && !system_wide_mode) {
        /* /allusers always means the installation for every account. This account's own copy is not touched. */
        FishRecord records[8]; DWORD error;
        int count=gather_records(records,8,NULL,&error);
        wcsncpy(own,destination,MAX_PATH-1); own[MAX_PATH-1]=0;
        registered_installation=FALSE; *destination=0;
        for (int i=0;i<count && !registered_installation;i++) if (records[i].machine && records[i].located && !records[i].empty) {
            wcscpy(destination,records[i].location);
            registered_installation=system_wide_mode=TRUE;
        }
    }
    if (!registered_installation) {
        if (request->all_users || service) {
            PWSTR programs=NULL;
            if (FAILED(SHGetKnownFolderPath(&FOLDERID_ProgramFiles,0,NULL,&programs))) return ERROR_BAD_PATHNAME;
            BOOL fits=wcslen(programs)<MAX_PATH-40;
            if (fits) swprintf(destination,32768,L"%ls\\Fish",programs);
            CoTaskMemFree(programs);
            if (!fits) return ERROR_BAD_PATHNAME;
            wcscpy(machine_default_dest,destination);
            system_wide_mode=new_machine_install=TRUE;
        }
        if (*request->dir) wcscpy(destination,request->dir);
        normalize_destination();
    }
    open_log(request->log,service || (system_wide_mode && admin),FALSE);
    setup_log(L"Fish " FISH_VERSION L" setup started as %ls%ls%ls",account_kind(),quiet_mode ? L", /quiet" : L"",offline_mode ? L", /offline" : L"");
    if (service && !request->all_users && new_machine_install)
        setup_log(L"The SYSTEM account has no desktop of its own, so Fish is installed for all users");
    if (registered_installation) {
        setup_log(L"Fish is already installed %ls in %ls; that installation is updated",system_wide_mode ? L"for all users" : L"for this account",destination);
        if (*request->dir && _wcsicmp(request->dir,destination)) setup_log(L"/dir %ls is not used: an installed Fish keeps its folder",request->dir);
    } else setup_log(L"New installation %ls in %ls",system_wide_mode ? L"for all users" : L"for this account",destination);
    if (*own) setup_log(L"This account also has its own Fish in %ls. It is left as it is; /uninstall run from this account removes it",own);
    if (!*destination) return ERROR_BAD_PATHNAME;
    if (system_wide_mode && !admin && (quiet_mode || new_machine_install)) {
        say(L"Installing or updating Fish for all users needs administrator rights. Start setup from an administrator "
            L"account or with your software distribution tool. Nothing was changed.",MB_ICONWARNING);
        return ERROR_ELEVATION_REQUIRED;
    }
    return ERROR_SUCCESS;
}
/* Everything setup would look at before installing, with nothing changed. */
static DWORD plan_report(void) {
    WCHAR self[MAX_PATH],text[1800]; Footer footer; ULONGLONG offset; Registration found;
    BOOL verified=FALSE,opaque=FALSE; HANDLE running[MAXIMUM_WAIT_OBJECTS];
    DWORD length=GetModuleFileNameW(NULL,self,MAX_PATH);
    HANDLE input=length && length<MAX_PATH ? CreateFileW(self,GENERIC_READ,FILE_SHARE_READ,NULL,OPEN_EXISTING,FILE_ATTRIBUTE_NORMAL,NULL) : INVALID_HANDLE_VALUE;
    if (input!=INVALID_HANDLE_VALUE) { verified=payload(input,&footer,&offset); CloseHandle(input); }
    DWORD records=check_registered(destination,NULL,&found);
    const WCHAR *folder=*found.adopt ? found.adopt : destination;
    int open=running_from(folder,running,MAXIMUM_WAIT_OBJECTS,&opaque);
    for (int i=0;i<open;i++) CloseHandle(running[i]);
    BOOL rights=system_wide_mode && !IsUserAnAdmin();
    swprintf(text,1800,L"Setup would %ls Fish " FISH_VERSION L" %ls in:\n%ls\n\n"
        L"This copy of setup: %ls\nEarlier Fish on record: %ls%ls\nFish running from that folder: %d%ls\n"
        L"Settings kept inside that folder: %ls\nAdministrator rights: %ls\n\nNothing was changed.",
        *found.previous ? L"update" : L"install",system_wide_mode ? L"for all users" : L"for this account",folder,
        verified ? L"complete and verified" : offline_mode ? L"damaged, and /offline rules out fetching another"
            : L"damaged; a fresh copy would be downloaded",
        records ? L"cannot be read cleanly; see the log" : *found.previous ? found.previous : L"none",
        found.other_count ? L" (and a second installation that would be replaced with it)" : L"",
        open,opaque ? L" (one could not be inspected)" : open ? L" (they would be closed)" : L"",
        holds_settings(folder) ? L"yes; they would be left in place" : L"none",
        rights ? L"needed and not held" : system_wide_mode ? L"held" : L"not needed");
    say(text,MB_ICONINFORMATION);
    return rights ? ERROR_ELEVATION_REQUIRED : records ? records : verified || !offline_mode ? ERROR_SUCCESS : ERROR_CRC;
}
static DWORD launch_removal(const WCHAR *product,const WCHAR *unused) {
    (void)unused;
    WCHAR program[MAX_PATH],command[1024]=L"";
    UINT length=GetSystemDirectoryW(program,MAX_PATH);
    if (!length || length>=MAX_PATH-14 || wcslen(product)!=38) return ERROR_BAD_PATHNAME;
    wcscat(program,L"\\msiexec.exe");
    if (!fish_quote(command,1024,program)) return ERROR_INVALID_PARAMETER;
    wcscat(command,L" /x "); wcscat(command,product); wcscat(command,L" /qn /norestart");
    append_msi_log(command,1024);
    STARTUPINFOW startup={.cb=sizeof(startup)}; PROCESS_INFORMATION process;
    if (!CreateProcessW(program,command,NULL,NULL,FALSE,CREATE_NO_WINDOW,NULL,NULL,&startup,&process)) return GetLastError();
    CloseHandle(process.hThread);
    DWORD wait=WaitForSingleObject(process.hProcess,5*60*1000),result=ERROR_TIMEOUT;
    if (wait==WAIT_OBJECT_0 && !GetExitCodeProcess(process.hProcess,&result)) result=GetLastError();
    if (wait==WAIT_FAILED) result=GetLastError();
    CloseHandle(process.hProcess); return result;
}
/* Removes every Fish this run is allowed to remove. Profiles and settings are never part of an installation
   and are left alone, as is anything in the folder that Fish did not install. */
static DWORD uninstall_fish(void) {
    FishRecord records[8]; DWORD error,result=ERROR_SUCCESS; BOOL restart=FALSE,admin=IsUserAnAdmin();
    BOOL left[2]={FALSE,FALSE};
    int count=gather_records(records,8,NULL,&error);
    if (error && error!=ERROR_BAD_CONFIGURATION) return error;
    if (!count) { setup_log(L"Fish is not installed for this account or this computer; there is nothing to remove"); return ERROR_SUCCESS; }
    for (int i=0;i<count;i++) {
        const FishRecord *r=&records[i];
        setup_log(L"Removing Fish %ls %ls (%ls) from %ls",r->version,r->product,r->machine ? L"all users" : L"this account",
            r->located ? r->location : L"a folder Windows did not record");
        if (r->machine && !admin) {
            setup_log(L"Not removed: an installation for all users needs administrator rights");
            result=ERROR_ELEVATION_REQUIRED; left[1]=TRUE; continue;
        }
        if (r->located && !r->empty) {
            issue_at(L"Close Fish",r->location,0);
            DWORD stopped=stop_running(r->location);
            if (stopped) { issue_at(L"Close Fish",r->location,stopped); result=stopped; left[r->machine]=TRUE; continue; }
        }
        issue_at(L"Remove Fish with Windows Installer",r->located ? r->location : NULL,0);
        DWORD removed=when_free(launch_removal,r->product,L"");
        setup_log(L"Windows Installer returned %lu",(unsigned long)removed);
        if (removed==ERROR_SUCCESS_REBOOT_REQUIRED) restart=TRUE;
        else if (removed && removed!=ERROR_UNKNOWN_PRODUCT) { issue_at(L"Remove Fish with Windows Installer",r->location,removed); result=removed; left[r->machine]=TRUE; continue; }
        if (r->located && !RemoveDirectoryW(r->location) && GetLastError()==ERROR_DIR_NOT_EMPTY)
            setup_log(L"%ls still holds files that were not part of the installation; they were left there",r->location);
    }
    /* The installers setup kept for repairs are of no further use once nothing of that kind is installed. */
    for (int machine=0;machine<2;machine++) {
        BOOL any=FALSE; PWSTR base=NULL; WCHAR cache[MAX_PATH];
        for (int i=0;i<count;i++) any=any || records[i].machine==machine;
        if (!any || left[machine] || FAILED(SHGetKnownFolderPath(machine ? &FOLDERID_ProgramFiles : &FOLDERID_LocalAppData,0,NULL,&base))) continue;
        if (wcslen(base)<MAX_PATH-40) {
            swprintf(cache,MAX_PATH,L"%ls\\Fish Setup Sources",base);
            if (safe_local_path(cache) && GetFileAttributesW(cache)!=INVALID_FILE_ATTRIBUTES) {
                issue_at(L"Remove the installers setup kept for repairs",cache,0);
                purge_tree(cache);
            }
        }
        CoTaskMemFree(base);
    }
    return result ? result : restart ? ERROR_SUCCESS_REBOOT_REQUIRED : ERROR_SUCCESS;
}
static int unattended(const Request *request) {
    quiet_mode=request->quiet;
    if (request->help) { MessageBoxW(NULL,usage_text,L"Fish setup",MB_OK|MB_ICONINFORMATION); return 0; }
    if (request->uninstall) {
        if (!quiet_mode && MessageBoxW(NULL,L"Remove Fish from this computer?\n\nYour profiles, shortcuts and settings are kept.",
                L"Fish setup",MB_OKCANCEL|MB_ICONQUESTION|MB_SETFOREGROUND)!=IDOK) return ERROR_INSTALL_USEREXIT;
        BOOL shared=system_account();
        if (!shared && IsUserAnAdmin()) {
            FishRecord records[8]; DWORD error;
            int count=gather_records(records,8,NULL,&error);
            for (int i=0;i<count;i++) shared=shared || records[i].machine;
        }
        open_log(request->log,shared,FALSE);
        setup_log(L"Fish " FISH_VERSION L" setup started as %ls to remove Fish%ls",account_kind(),quiet_mode ? L", /quiet" : L"");
        DWORD result=uninstall_fish();
        log_outcome(L"Removal",result);
        if (!quiet_mode) {
            WCHAR text[400];
            if (!result) wcscpy(text,L"Fish was removed. Your profiles and settings were kept.");
            else if (result==ERROR_SUCCESS_REBOOT_REQUIRED) wcscpy(text,L"Fish was removed. Restart Windows to finish clearing its files.");
            else if (result==ERROR_ELEVATION_REQUIRED) wcscpy(text,L"Fish is installed for all users, and removing it needs administrator rights. Nothing was removed from that installation.");
            else swprintf(text,400,L"Fish could not be removed (Windows code %lu). The setup log names the step:\n%ls",(unsigned long)result,log_path);
            MessageBoxW(NULL,text,L"Fish setup",MB_OK|(result && result!=ERROR_SUCCESS_REBOOT_REQUIRED ? MB_ICONWARNING : MB_ICONINFORMATION)|MB_SETFOREGROUND);
        }
        return (int)result;
    }
    installed_location();
    DWORD result=apply_request(request);
    if (result) { log_outcome(L"Setup",result); return (int)result; }
    if (request->plan) return (int)plan_report();
    result=install_resolved(run_msi);
    log_outcome(L"Installation",result);
    if (result==ERROR_SUCCESS && request->open && !launch_app()) setup_log(L"Fish was installed but could not be opened: %ls",status);
    return (int)result;
}
