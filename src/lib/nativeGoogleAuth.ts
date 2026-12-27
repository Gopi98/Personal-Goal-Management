import { Capacitor, registerPlugin } from '@capacitor/core';

interface NativeGoogleAuthPlugin {
  hasBuiltInWebClientId(): Promise<{ configured: boolean }>;
  signIn(options: { webClientId?: string }): Promise<{
    idToken: string;
    email?: string;
    displayName?: string;
  }>;
  signOut(): Promise<void>;
}

const NativeGoogleAuth = registerPlugin<NativeGoogleAuthPlugin>('NativeGoogleAuth');

const STORAGE_WEB_CLIENT_ID = 'drive_google_web_client_id';

export const getStoredGoogleWebClientId = (): string => {
  try {
    const saved = localStorage.getItem(STORAGE_WEB_CLIENT_ID);
    if (saved && saved.trim()) return saved.trim();
  } catch {}
  const envId = (import.meta as any)?.env?.VITE_GOOGLE_WEB_CLIENT_ID;
  return typeof envId === 'string' ? envId.trim() : '';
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
