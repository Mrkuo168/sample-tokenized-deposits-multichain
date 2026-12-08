import { createRouter, createWebHistory } from 'vue-router';
import DashboardPage from './pages/DashboardPage.vue';

export const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/', component: DashboardPage },
    { path: '/mint', component: () => import('./pages/MintPage.vue') },
    { path: '/redeem', component: () => import('./pages/RedeemPage.vue') },
    { path: '/history', component: () => import('./pages/HistoryPage.vue') },
    { path: '/fx', component: () => import('./pages/FxPage.vue') },
    { path: '/on-chain', component: () => import('./pages/OnChainPage.vue') },
    { path: '/settings', component: () => import('./pages/SettingsPage.vue') },
    { path: '/:pathMatch(.*)*', redirect: '/' },
  ],
});
