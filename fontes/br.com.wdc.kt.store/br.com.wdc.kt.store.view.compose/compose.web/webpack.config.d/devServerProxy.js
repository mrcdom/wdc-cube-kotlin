// Proxy the API's requests and the products' images to the backend server
// (Overrides the minimal Gradle DSL proxy with full options)
const backendUrl = (typeof process !== 'undefined' && process.env.BASE_URL) || 'http://localhost:8080';

config.devServer = config.devServer || {};

// Disable live-reload and HMR to avoid full page reload when backend restarts
config.devServer.hot = false;
config.devServer.liveReload = false;

// Always set the full proxy config with proper options
config.devServer.proxy = [
    {
        context: ['/api', '/image'],
        target: backendUrl,
        changeOrigin: true,
        secure: false
    }
];
