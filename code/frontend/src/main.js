import { createApp } from 'vue';
import { createPinia } from 'pinia';
import App from './App.vue';
import PrototypeApp from './prototype/PrototypeApp.vue';
import { router } from './router';
import '../styles.css';
import './identity.css';
import './workspace.css';

const params = new URLSearchParams(window.location.search);
const isPrototypeMode = params.has('screen') || params.get('prototype') === '1';

const app = createApp(isPrototypeMode ? PrototypeApp : App);
app.use(createPinia());
if (!isPrototypeMode) {
  app.use(router);
}
app.mount('#app');
