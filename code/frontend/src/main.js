import { createApp } from 'vue';
import { createPinia } from 'pinia';
import App from './App.vue';
import { router } from './router';
import '../styles.css';
import './identity.css';
import './workspace.css';

const params = new URLSearchParams(window.location.search);
const isPrototypeMode = params.has('screen') || params.get('prototype') === '1';

async function bootstrap() {
  if (isPrototypeMode) {
    const { default: PrototypeApp } = await import('./prototype/PrototypeApp.vue');
    const protoApp = createApp(PrototypeApp);
    protoApp.use(createPinia());
    protoApp.mount('#app');
    return;
  }

  const app = createApp(App);
  app.use(createPinia());
  app.use(router);
  app.mount('#app');
}

bootstrap();
