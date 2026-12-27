import React, { useEffect, useState } from 'react';
import {
  GoogleAuthProvider,
  UserCredential,
  getRedirectResult,
  signInWithPopup,
  signInWithRedirect,
} from 'firebase/auth';
import { ArrowUpRight, CheckCircle2, Info, Loader2, RefreshCw, Zap } from 'lucide-react';
import { auth } from '../lib/firebase';

interface HandOffLinks {
  email: string;
  deepLinkUrl: string;
  intentUrl: string;
}

const buildDeepLinkFromResult = (result: UserCredential): HandOffLinks | null => {
  const credential = GoogleAuthProvider.credentialFromResult(result);
  const idToken = credential?.idToken || '';
  const accessToken = credential?.accessToken || '';
  if (!idToken && !accessToken) {
    return null;
  }

  const parts: string[] = [];
  if (idToken) parts.push(`idToken=${encodeURIComponent(idToken)}`);
  if (accessToken) parts.push(`accessToken=${encodeURIComponent(accessToken)}`);
  const fragment = parts.join('&');

  return {
    email: result.user?.email || 'your Google account',
    deepLinkUrl: `driveos://auth#${fragment}`,
    intentUrl: `intent://auth#${fragment}#Intent;scheme=driveos;package=io.github.gopi98.driveos;end`,
  };
};

export const MobileAuthBridge: React.FC = () => {
  const [isWorking, setIsWorking] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [handoff, setHandoff] = useState<HandOffLinks | null>(null);

  const completeHandoff = (result: UserCredential) => {
    const links = buildDeepLinkFromResult(result);
    if (!links) {
      setError('Google did not return an OAuth credential. Please try signing in again.');
      return;
    }
    setHandoff(links);
    try {
      window.location.href = links.deepLinkUrl;
    } catch {}
  };

  useEffect(() => {
    let active = true;
    getRedirectResult(auth)
      .then((result) => {
        if (active && result) {
          completeHandoff(result);
        }
      })
      .catch((err: any) => {
        if (active && err?.message) {
          setError(err.message);
        }
      });
    return () => {
      active = false;
    };
  }, []);

  const handleContinueWithGoogle = async () => {
    setError(null);
    setIsWorking(true);
    const provider = new GoogleAuthProvider();
    provider.addScope('profile');
    provider.addScope('email');
    provider.setCustomParameters({ prompt: 'select_account' });

    try {
      const result = await signInWithPopup(auth, provider);
      completeHandoff(result);
    } catch (err: any) {
      const code = err?.code || '';
      if (
        code === 'auth/popup-blocked' ||
        code === 'auth/operation-not-supported-in-this-environment'
      ) {
        try {
          await signInWithRedirect(auth, provider);
          return;
        } catch (redirErr: any) {
          setError(redirErr?.message || 'Could not start Google redirect sign-in.');
        }
      } else if (code !== 'auth/popup-closed-by-user' && code !== 'auth/cancelled-popup-request') {
        setError(err?.message || 'Google Sign-In failed. Please try again.');
      }
    } finally {
      setIsWorking(false);
    }
  };

  return (
    <div className="min-h-screen flex items-center justify-center px-6 py-10 relative overflow-y-auto bg-[#050505] text-white">
      <div className="mesh-bg" />
      <div className="noise" />
      <div className="relative z-10 glass-card p-7 sm:p-10 max-w-md w-full text-center space-y-6 rounded-[36px] border border-white/10 bg-white/[0.03]">
        <div className="w-16 h-16 sm:w-20 sm:h-20 bg-blue-600 rounded-3xl mx-auto flex items-center justify-center shadow-[0_0_50px_rgba(37,99,235,0.45)]">
          <Zap className="w-8 h-8 sm:w-10 sm:h-10 text-white" />
        </div>

        <div className="space-y-2">
          <span className="inline-block px-3 py-1 rounded-full text-[10px] font-bold uppercase tracking-widest bg-cyan-500/15 text-cyan-300 border border-cyan-500/30">
            Drive OS Android Sign-In
          </span>
          <h1 className="text-2xl font-black tracking-wide text-white">
            {handoff ? 'Signed In Successfully' : 'Sign In with Google'}
          </h1>
          <p className="text-slate-300 text-sm leading-relaxed">
            {handoff
              ? `Connected as ${handoff.email}. Returning you to the Drive OS app with all your goals and habits.`
              : 'Authenticate in Chrome to sync your Firebase goals, tasks, habits, and focus vault directly into Drive OS.'}
          </p>
        </div>

        {error && (
          <div className="text-left rounded-2xl border border-amber-500/40 bg-amber-500/10 p-3.5 text-xs text-amber-200 flex items-start gap-2.5">
            <Info className="w-4 h-4 text-amber-300 shrink-0 mt-0.5" />
            <span className="leading-relaxed">{error}</span>
          </div>
        )}

        {handoff ? (
          <div className="space-y-3">
            <div className="flex items-center justify-center gap-2 text-emerald-300 text-xs font-bold uppercase tracking-wider">
              <CheckCircle2 className="w-4 h-4" />
              <span>Account Verified</span>
            </div>

            <a
              href={handoff.intentUrl}
              className="w-full py-4 px-5 bg-emerald-400 hover:bg-emerald-300 text-black font-black tracking-wider uppercase text-sm rounded-2xl flex items-center justify-center gap-2 transition-colors shadow-[0_0_30px_rgba(52,211,153,0.35)]"
            >
              <span>Open Drive OS App</span>
              <ArrowUpRight className="w-4 h-4" />
            </a>

            <a
              href={handoff.deepLinkUrl}
              className="w-full py-3 px-4 bg-white/10 hover:bg-white/15 text-white font-semibold text-xs uppercase tracking-wider rounded-2xl flex items-center justify-center gap-2 transition-colors"
            >
              <span>Alternate Return Link</span>
            </a>

            <button
              type="button"
              onClick={() => {
                setHandoff(null);
                setError(null);
              }}
              className="w-full py-2.5 text-slate-400 hover:text-slate-200 text-xs font-semibold uppercase tracking-wider flex items-center justify-center gap-1.5"
            >
              <RefreshCw className="w-3.5 h-3.5" />
              <span>Use a Different Google Account</span>
            </button>
          </div>
        ) : (
          <div className="space-y-3">
            <button
              type="button"
              onClick={handleContinueWithGoogle}
              disabled={isWorking}
              className="w-full py-4 px-5 bg-white text-black font-black tracking-widest uppercase text-sm rounded-2xl hover:bg-slate-200 disabled:opacity-60 transition-colors flex items-center justify-center gap-2"
            >
              {isWorking ? (
                <>
                  <Loader2 className="w-4 h-4 animate-spin" />
                  <span>Opening Google...</span>
                </>
              ) : (
                <span>Continue with Google</span>
              )}
            </button>
            <p className="text-[11px] text-slate-400 leading-relaxed">
              After choosing your Google account, Chrome will send you straight back into Drive OS.
            </p>
          </div>
        )}
      </div>
    </div>
  );
};
