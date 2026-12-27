// ReduzVídeo — hospeda version.json/página; o APK (47 MB) passa do limite
// de 25 MB por arquivo dos assets da Cloudflare, então /ReduzVideo.apk
// redireciona para o APK da release no GitHub (mesmo arquivo assinado).
const APK_RELEASE = 'https://github.com/diegovansavis/reduzvideo/releases/download/v1.1.0/ReduzVideo.apk';
export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.pathname === '/ReduzVideo.apk') return Response.redirect(APK_RELEASE, 302);
    return env.ASSETS.fetch(request);
  },
};
