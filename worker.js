// ReduzVídeo — só hospeda os arquivos estáticos (version.json + APK).
export default {
  async fetch(request, env) {
    return env.ASSETS.fetch(request);
  },
};
