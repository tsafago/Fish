#ifndef FISH_COAST_THEME_H
#define FISH_COAST_THEME_H

typedef enum { COAST_AUTO, COAST_LIGHT, COAST_DARK } CoastTheme;

static CoastTheme coast_theme_name(const WCHAR *name) {
    if (name && !_wcsicmp(name,L"light")) return COAST_LIGHT;
    if (name && !_wcsicmp(name,L"dark")) return COAST_DARK;
    return COAST_AUTO;
}

static BOOL coast_is_dark(CoastTheme chosen,BOOL inherit) {
    WCHAR name[8];
    if (chosen==COAST_AUTO && inherit) {
        DWORD length=GetEnvironmentVariableW(L"FISH_COAST_THEME",name,ARRAYSIZE(name));
        if (length && length<ARRAYSIZE(name)) chosen=coast_theme_name(name);
    }
    if (chosen!=COAST_AUTO) return chosen==COAST_DARK;
    DWORD light=1,size=sizeof(light);
    return RegGetValueW(HKEY_CURRENT_USER,L"Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize",
        L"AppsUseLightTheme",RRF_RT_REG_DWORD,NULL,&light,&size)==ERROR_SUCCESS && light==0;
}

static BOOL coast_high_contrast(void) {
    HIGHCONTRASTW high={.cbSize=sizeof(high)};
    return SystemParametersInfoW(SPI_GETHIGHCONTRAST,sizeof(high),&high,0) && (high.dwFlags&HCF_HIGHCONTRASTON);
}

static BOOL coast_allows_animation(void) {
    BOOL enabled=FALSE;
    return SystemParametersInfoW(SPI_GETCLIENTAREAANIMATION,0,&enabled,0) && enabled;
}
#endif
