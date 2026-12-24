/* Two things only a fresh copy of an installer can settle: this setup arrived damaged, or Windows has lost
   the installer of the Fish it is asked to replace. Both are published at Fish's releases, so setup fetches
   the one it needs over HTTPS and then checks it exactly as it checks itself. /offline turns this off.
   Setup carries no older installer of its own. */
#include <winhttp.h>
#include <wctype.h>
#define RELEASE_HOST L"github.com"
#define RELEASE_LIMIT (400ULL*1024*1024)

static BOOL release_version(const WCHAR *version) {
    size_t length=wcslen(version); int dots=0;
    if (!length || length>20 || !iswdigit(version[0]) || !iswdigit(version[length-1])) return FALSE;
    for (size_t i=0;i<length;i++) {
        if (version[i]==L'.') { if (version[i-1]==L'.') return FALSE; dots++; }
        else if (!iswdigit(version[i])) return FALSE;
    }
    return dots==2;
}
static DWORD download_release(const WCHAR *version,const WCHAR *folder,WCHAR file[MAX_PATH]) {
    WCHAR path[160]; DWORD result=ERROR_SUCCESS,status=0,size=sizeof(status);
    if (offline_mode) return ERROR_NOT_CONNECTED;
    if (!release_version(version)) return ERROR_INVALID_PARAMETER;
    if (!unique_child(folder,L"\\download-",file)) return ERROR_FILENAME_EXCED_RANGE;
    swprintf(path,160,L"/tsafago/Fish/releases/download/v%ls/Fish-%ls-setup.exe",version,version);
    setup_log(L"Downloading https://%ls%ls",RELEASE_HOST,path);
    HINTERNET session=WinHttpOpen(L"Fish-setup/" FISH_VERSION,WINHTTP_ACCESS_TYPE_AUTOMATIC_PROXY,WINHTTP_NO_PROXY_NAME,WINHTTP_NO_PROXY_BYPASS,0);
    HINTERNET connection=NULL,request=NULL; HANDLE output=INVALID_HANDLE_VALUE;
    if (!session) return GetLastError();
    WinHttpSetTimeouts(session,15000,15000,30000,60000);
    connection=WinHttpConnect(session,RELEASE_HOST,INTERNET_DEFAULT_HTTPS_PORT,0);
    if (connection) request=WinHttpOpenRequest(connection,L"GET",path,NULL,WINHTTP_NO_REFERER,WINHTTP_DEFAULT_ACCEPT_TYPES,WINHTTP_FLAG_SECURE);
    /* Redirects are followed by default, and never from HTTPS down to HTTP. */
    if (!request || !WinHttpSendRequest(request,WINHTTP_NO_ADDITIONAL_HEADERS,0,WINHTTP_NO_REQUEST_DATA,0,0,0)
            || !WinHttpReceiveResponse(request,NULL)
            || !WinHttpQueryHeaders(request,WINHTTP_QUERY_STATUS_CODE|WINHTTP_QUERY_FLAG_NUMBER,WINHTTP_HEADER_NAME_BY_INDEX,&status,&size,WINHTTP_NO_HEADER_INDEX))
        result=GetLastError();
    else if (status!=200) result=status==404 ? ERROR_FILE_NOT_FOUND : ERROR_BAD_NET_RESP;
    if (!result) {
        ULONGLONG expected=0,total=0; WCHAR length[32]; size=sizeof(length);
        if (WinHttpQueryHeaders(request,WINHTTP_QUERY_CONTENT_LENGTH,WINHTTP_HEADER_NAME_BY_INDEX,length,&size,WINHTTP_NO_HEADER_INDEX))
            expected=_wcstoui64(length,NULL,10);
        output=CreateFileW(file,GENERIC_WRITE,0,NULL,CREATE_NEW,FILE_ATTRIBUTE_NORMAL,NULL);
        if (output==INVALID_HANDLE_VALUE) result=GetLastError();
        else if (expected>RELEASE_LIMIT) result=ERROR_FILE_TOO_LARGE;
        BYTE *buffer=result ? NULL : HeapAlloc(GetProcessHeap(),0,65536);
        if (!result && !buffer) result=ERROR_OUTOFMEMORY;
        int last=-1;
        while (!result) {
            DWORD got=0,wrote=0;
            if (!WinHttpReadData(request,buffer,65536,&got)) { result=GetLastError(); break; }
            if (!got) break;
            if (!WriteFile(output,buffer,got,&wrote,NULL)) { result=GetLastError(); break; }
            if (wrote!=got) { result=ERROR_WRITE_FAULT; break; }
            total+=got;
            if (total>RELEASE_LIMIT) { result=ERROR_FILE_TOO_LARGE; break; }
            int percent=expected ? (int)(total*100/expected) : -1;
            if (window && percent>=0 && percent!=last) PostMessageW(window,PREPARING,min(percent,99),0);
            last=percent;
        }
        if (!result && expected && total!=expected) result=ERROR_HANDLE_EOF;
        if (buffer) HeapFree(GetProcessHeap(),0,buffer);
        setup_log(L"Download ended with code %lu after %llu bytes",(unsigned long)result,total);
    } else setup_log(L"Download did not start: code %lu, HTTP status %lu",(unsigned long)result,(unsigned long)status);
    if (output!=INVALID_HANDLE_VALUE) { CloseHandle(output); if (result) DeleteFileW(file); }
    if (request) WinHttpCloseHandle(request);
    if (connection) WinHttpCloseHandle(connection);
    WinHttpCloseHandle(session);
    return result;
}
/* The downloaded setup is opened so that it disappears when the handle closes; nothing is ever run from it. */
static HANDLE fetched_setup(const WCHAR *version,const WCHAR *cache,Footer *footer,ULONGLONG *offset,DWORD *error) {
    WCHAR file[MAX_PATH];
    *error=download_release(version,cache,file);
    if (*error) return INVALID_HANDLE_VALUE;
    HANDLE setup=CreateFileW(file,GENERIC_READ,FILE_SHARE_READ|FILE_SHARE_DELETE,NULL,OPEN_EXISTING,FILE_FLAG_DELETE_ON_CLOSE,NULL);
    if (setup==INVALID_HANDLE_VALUE) { *error=GetLastError(); DeleteFileW(file); return setup; }
    if (!payload(setup,footer,offset)) { CloseHandle(setup); *error=ERROR_CRC; return INVALID_HANDLE_VALUE; }
    return setup;
}
/* The published Fish 0.10.4 package is the one older package setup knows byte for byte. */
static BOOL released_package(const Footer *footer) {
    return footer->length==released_msi.length && !memcmp(footer->hash,released_msi.hash,32);
}
/* Where nothing can be downloaded, a person can put the published Fish-0.10.4-setup.exe in the folder this
   setup is run from. It is never run. Its MSI is read out of it, and only when that is the published package;
   any other file with that name is ignored, wherever the folder is. */
static HANDLE released_beside(const WCHAR *folder,ULONGLONG *offset) {
    WCHAR file[MAX_PATH]; Footer footer; BY_HANDLE_FILE_INFORMATION info;
    if (wcslen(folder)+30>=MAX_PATH) return INVALID_HANDLE_VALUE;
    swprintf(file,MAX_PATH,L"%ls\\Fish-0.10.4-setup.exe",folder);
    HANDLE setup=CreateFileW(file,GENERIC_READ,FILE_SHARE_READ,NULL,OPEN_EXISTING,
        FILE_FLAG_OPEN_REPARSE_POINT|FILE_FLAG_SEQUENTIAL_SCAN,NULL);
    if (setup==INVALID_HANDLE_VALUE) return setup;
    if (GetFileInformationByHandle(setup,&info) && !(info.dwFileAttributes&(FILE_ATTRIBUTE_DIRECTORY|FILE_ATTRIBUTE_REPARSE_POINT))
            && payload_footer(setup,&footer,offset) && released_package(&footer) && payload(setup,&footer,offset)) {
        setup_log(L"The published Fish 0.10.4 installer is beside this setup and is used in place of a download: %ls",file);
        return setup;
    }
    setup_log(L"A file beside this setup is not the published Fish 0.10.4 installer and is ignored: %ls",file);
    CloseHandle(setup); return INVALID_HANDLE_VALUE;
}
/* The installer Windows Installer needs in order to remove `product`. It is used only if it is that very
   package: the product Windows has on record, built as the package Windows has on record, and for the
   published 0.10.4 the exact bytes as well. */
static DWORD fetch_original(const WCHAR *product,const WCHAR *version,const WCHAR *cache,WCHAR msi[MAX_PATH],HANDLE *hold) {
    Footer footer; ULONGLONG offset; DWORD result; WCHAR name[64],code[39],registered[39],package[39]; DWORD size=39;
    issue_at(L"Download the installer of the Fish being replaced, which Windows no longer has",cache,0);
    HANDLE setup=fetched_setup(version,cache,&footer,&offset,&result);
    if (setup==INVALID_HANDLE_VALUE) return result;
    if (!_wcsicmp(product,RELEASED_PRODUCT) && !released_package(&footer)) {
        issue_at(L"Check that the downloaded installer is the published Fish 0.10.4",cache,ERROR_INSTALL_PACKAGE_INVALID);
        CloseHandle(setup); return ERROR_INSTALL_PACKAGE_INVALID;
    }
    swprintf(name,64,L"Fish-%ls.msi",version);
    result=stage_source(setup,offset,&footer,cache,name,msi,hold);
    CloseHandle(setup);
    if (!result) {
        issue_at(L"Check that the downloaded installer is the one Windows has on record",msi,0);
        MSIHANDLE db=0;
        if (package_product(msi,code) || _wcsicmp(code,product)) result=ERROR_INSTALL_PACKAGE_INVALID;
        else if (!MsiGetProductInfoW(product,INSTALLPROPERTY_PACKAGECODE,registered,&size)
                && (MsiOpenDatabaseW(msi,MSIDBOPEN_READONLY,&db) || !inventory_package_code(db,package) || _wcsicmp(package,registered)))
            result=ERROR_INSTALL_PACKAGE_INVALID;
        if (db) MsiCloseHandle(db);
    }
    if (result && *hold!=INVALID_HANDLE_VALUE) { CloseHandle(*hold); *hold=INVALID_HANDLE_VALUE; }
    return result;
}
