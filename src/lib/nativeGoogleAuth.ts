import { Capacitor, registerPlugin } from '@capacitor/core';
import type { PluginListenerHandle } from '@capacitor/core';

export interface BrowserAuthPayload {
  hasPending?: boolean;
  idToken?: string;
  accessToken?: string;
  error?: string;
}

interface NativeGoogleAuthPlugin {
  hasBuiltInWebClientId(): Promise<{ configured: boolean }>;
  openExternalBrowser(options: { url: string }): Promise<void>;
  consumePendingBrowserAuth(): Promise<BrowserAuthPayload>;
  signIn(options: { webClientId?: string }): Promise<{
    idToken: string;
    email?: string;
    displayName?: string;
  }>;
  signOut(): Promise<void>;
  addListener(
    eventName: 'browserAuthReceived',
    listenerFunc: (data: BrowserAuthPayload) => void
  ): Promise<PluginListenerHandle>;
}

const NativeGoogleAuth = registerPlugin<NativeGoogleAuthPlugin>('NativeGoogleAuth');

const STORAGE_WEB_CLIENT_ID = 'drive_google_web_client_id';

export const DEFAULT_GOOGLE_WEB_CLIENT_ID =
  '440823586103-bq9je5ed8o6mfnd9u8l47p96p1n4hce4.apps.googleusercontent.com';

export const MOBILE_AUTH_BRIDGE_URL =
  'https://gopi98.github.io/Personal-Goal-Management/?mobileAuth=1';

export const getStoredGoogleWebClientId = (): string => {
  try {
    const saved = localStorage.getItem(STORAGE_WEB_CLIENT_ID);
    if (saved && saved.trim()) return saved.trim();
  } catch {}
  const envId = (import.meta as any)?.env?.VITE_GOOGLE_WEB_CLIENT_ID;
  if (typeof envId === 'string' && envId.trim()) {
    return envId.trim();
  }
  return DEFAULT_GOOGLE_WEB_CLIENT_ID;
};

export const setStoredGoogleWebClientId = (clientId: string) => {
  try {
    const trimmed = clientId.trim();
    if (trimmed) {
      localStorage.setItem(STORAGE_WEB_CLIENT_ID, trimmed);
    } else {
      localStorage.removeItem(STORAGE_WEB_CLIENT_ID);
    }
  } catch {}
};

export const openBrowserGoogleSignIn = async (url: string = MOBILE_AUTH_BRIDGE_URL): Promise<void> => {
  if (!(Capacitor.isNativePlatform() && Capacitor.getPlatform() === 'android')) {
    throw new Error('NOT_ANDROID_NATIVE');
  }
  await NativeGoogleAuth.openExternalBrowser({ url });
};

export const consumePendingBrowserAuth = async (): Promise<BrowserAuthPayload> => {
  if (!(Capacitor.isNativePlatform() && Capacitor.getPlatform() === 'android')) {
    return { hasPending: false };
  }
  return NativeGoogleAuth.consumePendingBrowserAuth();
};

export const addBrowserAuthListener = async (
  cb: (data: BrowserAuthPayload) => void
): Promise<PluginListenerHandle | null> => {
  if (!(Capacitor.isNativePlatform() && Capacitor.getPlatform() === 'android')) {
    return null;
  }
  return NativeGoogleAuth.addListener('browserAuthReceived', cb);
};

export const nativeGoogleSignIn = async (explicitWebClientId?: string): Promise<string> => {
  if (!(Capacitor.isNativePlatform() && Capacitor.getPlatform() === 'android')) {
    throw new Error('NOT_ANDROID_NATIVE');
  }
  const clientId = (explicitWebClientId || getStoredGoogleWebClientId()).trim();
  const res = await NativeGoogleAuth.signIn({ webClientId: clientId });
  if (!res?.idToken) {
    throw new Error('No Google ID token returned.');
  }
  return res.idToken;
};

export const nativeGoogleSignOut = async (): Promise<void> => {
  if (Capacitor.isNativePlatform() && Capacitor.getPlatform() === 'android') {
    try {
      await NativeGoogleAuth.signOut();
    } catch {}
  }
};
