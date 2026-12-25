import React, { useState, useEffect, useRef } from 'react';
import { motion, AnimatePresence } from 'motion/react';
import {
  Shield,
  Bot,
  Send,
  Lock,
  Unlock,
  Clock,
  Sparkles,
  X,
  CheckCircle2,
  AlertTriangle,
  ExternalLink
} from 'lucide-react';
import { useHub, addTimeBankBalance } from '../lib/HubContext';
import { evaluateGatekeeperRequest, GatekeeperStrictness, getStoredGeminiApiKey } from '../lib/gemini';
import { AppBlockerBridge, getStoredStrictness, isAndroidNative } from '../lib/appBlocker';

interface GatekeeperModalProps {
  isOpen: boolean;
  packageName: string;
  appName: string;
  onClose: () => void;
  onUnlocked?: (minutes: number) => void;
}

interface ChatMessage {
  role: 'user' | 'model';
  text: string;
  decision?: 'approve' | 'deny' | 'negotiate';
  grantedMinutes?: number;
  usedFallback?: boolean;
}

export const GatekeeperModal: React.FC<GatekeeperModalProps> = ({
  isOpen,
  packageName,
  appName,
  onClose,
  onUnlocked
}) => {
  const { goals, tasks } = useHub();
  const [strictness] = useState<GatekeeperStrictness>(() => getStoredStrictness());
  const [vaultBalance, setVaultBalance] = useState<number>(() => {
    try {
      return parseInt(localStorage.getItem('timeBankBalance') || '45', 10);
    } catch {
      return 45;
    }
  });
  const [messages, setMessages] = useState<ChatMessage[]>([]);
  const [input, setInput] = useState('');
  const [isThinking, setIsThinking] = useState(false);
  const [approvedMinutes, setApprovedMinutes] = useState<number | null>(null);
  const [usedOfflineFallback, setUsedOfflineFallback] = useState(false);
  const scrollRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!isOpen) return;
    try {
      setVaultBalance(parseInt(localStorage.getItem('timeBankBalance') || '45', 10));
    } catch {}
    setApprovedMinutes(null);
    setUsedOfflineFallback(false);
    setInput('');

    const pendingA = tasks.filter((t) => !t.completed && t.priority === 'A').slice(0, 2);
    const goalHint = pendingA.length > 0
      ? ` You still have "${pendingA[0].title}" marked Priority A.`
      : '';

    setMessages([
      {
        role: 'model',
        text: `${appName} is shielded.${goalHint} Why do you need to open it right now, and for how many minutes?`
      }
    ]);
  }, [isOpen, packageName, appName]);

  useEffect(() => {
    if (scrollRef.current) {
      scrollRef.current.scrollTop = scrollRef.current.scrollHeight;
    }
  }, [messages, isThinking]);

  const handleSend = async (customText?: string) => {
    const text = (customText ?? input).trim();
    if (!text || isThinking) return;

    const nextMessages: ChatMessage[] = [...messages, { role: 'user', text }];
    setMessages(nextMessages);
    if (!customText) setInput('');
    setIsThinking(true);

    try {
      const historyForAi = nextMessages.slice(0, -1).map((m) => ({ role: m.role, text: m.text }));
      const result = await evaluateGatekeeperRequest({
        appName,
        packageName,
        userMessage: text,
        history: historyForAi,
        strictness,
        vaultBalance,
        goals,
        tasks
      });

      if (result.usedFallback) {
        setUsedOfflineFallback(true);
      }

      setMessages((prev) => [
        ...prev,
        {
          role: 'model',
          text: result.reply,
          decision: result.decision,
          grantedMinutes: result.grantedMinutes,
          usedFallback: result.usedFallback
        }
      ]);

      if (result.decision === 'approve' && result.grantedMinutes > 0) {
        setApprovedMinutes(result.grantedMinutes);
        await AppBlockerBridge.grantPass({
          packageName,
          minutes: result.grantedMinutes,
          deductFromVault: false,
          reason: `AI Gatekeeper Pass (${appName} - ${result.grantedMinutes}m)`,
          launchApp: false
        });
        onUnlocked?.(result.grantedMinutes);
      }
    } finally {
      setIsThinking(false);
    }
  };

  const handleOpenGrantedApp = async () => {
    const mins = approvedMinutes || 5;
    await AppBlockerBridge.grantPass({
      packageName,
      minutes: mins,
      deductFromVault: false,
      reason: `AI Gatekeeper Pass (${appName} - ${mins}m)`,
      launchApp: true
    });
    onClose();
  };

  const handleSpendVault = async (mins: number) => {
    if (vaultBalance < mins) return;
    await addTimeBankBalance(-mins, `Unlocked ${appName} (${mins}m via Vault)`);
    const nextBal = Math.max(0, vaultBalance - mins);
    setVaultBalance(nextBal);
    await AppBlockerBridge.grantPass({
      packageName,
      minutes: mins,
      deductFromVault: false,
      reason: `Vault Unlock (${appName} - ${mins}m)`,
      launchApp: isAndroidNative()
    });
    onUnlocked?.(mins);
    onClose();
  };

  const quickPrompts = [
    'Replying to an urgent message, 3 mins',
    'Looking up a work tutorial, 5 mins',
    'Taking a planned 5m break'
  ];

  return (
    <AnimatePresence>
      {isOpen && (
        <motion.div
          initial={{ opacity: 0 }}
          animate={{ opacity: 1 }}
          exit={{ opacity: 0 }}
          className="fixed inset-0 z-[200] bg-slate-950/90 backdrop-blur-2xl flex items-center justify-center p-4"
        >
          <motion.div
            initial={{ scale: 0.94, y: 20, opacity: 0 }}
            animate={{ scale: 1, y: 0, opacity: 1 }}
            exit={{ scale: 0.94, y: 20, opacity: 0 }}
            className="w-full max-w-lg rounded-[32px] bg-[#090d16] border border-slate-800 shadow-[0_30px_80px_rgba(0,0,0,0.85)] overflow-hidden flex flex-col max-h-[90dvh]"
          >
            {/* Header */}
            <div className="px-6 py-5 border-b border-slate-800/80 flex items-center justify-between bg-gradient-to-r from-blue-950/40 via-slate-900 to-cyan-950/30">
              <div className="flex items-center space-x-3 min-w-0">
                <div className="w-11 h-11 rounded-2xl bg-blue-600/20 border border-blue-500/30 flex items-center justify-center flex-shrink-0">
                  <Shield className="w-5 h-5 text-cyan-400" />
                </div>
                <div className="min-w-0">
                  <div className="flex items-center gap-2">
                    <h3 className="text-base font-black text-white truncate">{appName}</h3>
                    <span className="text-[10px] font-black uppercase tracking-wider px-2 py-0.5 rounded-full bg-cyan-500/15 text-cyan-400 border border-cyan-500/20">
                      {strictness}
                    </span>
                  </div>
                  <p className="text-xs text-slate-400">AI Gatekeeper • Vault: {vaultBalance}m available</p>
                </div>
              </div>
              <button
                onClick={onClose}
                className="p-2 rounded-xl bg-slate-800/60 hover:bg-slate-700 text-slate-400 hover:text-white transition-colors"
                aria-label="Close Gatekeeper"
              >
                <X className="w-4 h-4" />
              </button>
            </div>

            {usedOfflineFallback && !getStoredGeminiApiKey() && (
              <div className="px-5 py-2 bg-amber-950/40 border-b border-amber-500/20 text-[11px] text-amber-200/90">
                Smart Offline Gatekeeper active. Add your Gemini API key in <strong>App Shield</strong> for full AI reasoning.
              </div>
            )}

            {/* Chat Area */}
            <div ref={scrollRef} className="flex-1 overflow-y-auto p-5 space-y-3 min-h-[240px]">
              {messages.map((m, idx) => (
                <div
                  key={idx}
                  className={`flex ${m.role === 'user' ? 'justify-end' : 'justify-start'}`}
                >
                  <div
                    className={`max-w-[85%] rounded-2xl px-4 py-3 text-sm leading-relaxed ${
                      m.role === 'user'
                        ? 'bg-blue-600 text-white rounded-br-sm'
                        : m.decision === 'approve'
                        ? 'bg-emerald-950/60 border border-emerald-500/30 text-emerald-100 rounded-bl-sm'
                        : m.decision === 'deny'
                        ? 'bg-rose-950/50 border border-rose-500/30 text-rose-100 rounded-bl-sm'
                        : 'bg-slate-900 border border-slate-800 text-slate-200 rounded-bl-sm'
                    }`}
                  >
                    {m.role === 'model' && (
                      <div className="flex items-center gap-1.5 mb-1 text-[10px] font-black uppercase tracking-widest opacity-80">
                        {m.decision === 'approve' ? (
                          <>
                            <CheckCircle2 className="w-3.5 h-3.5 text-emerald-400" />
                            <span className="text-emerald-400">Pass Granted • {m.grantedMinutes}m</span>
                          </>
                        ) : m.decision === 'deny' ? (
                          <>
                            <AlertTriangle className="w-3.5 h-3.5 text-rose-400" />
                            <span className="text-rose-400">Access Held</span>
                          </>
                        ) : (
                          <>
                            <Bot className="w-3.5 h-3.5 text-cyan-400" />
                            <span className="text-cyan-400">Gatekeeper</span>
                          </>
                        )}
                      </div>
                    )}
                    <p>{m.text}</p>
                  </div>
                </div>
              ))}

              {isThinking && (
                <div className="flex justify-start">
                  <div className="bg-slate-900 border border-slate-800 rounded-2xl rounded-bl-sm px-4 py-3 text-xs text-cyan-400 flex items-center gap-2">
                    <Sparkles className="w-3.5 h-3.5 animate-spin" />
                    <span>Evaluating against your goals...</span>
                  </div>
                </div>
              )}
            </div>

            {/* Footer Actions */}
            <div className="p-4 border-t border-slate-800/80 bg-slate-950/80 space-y-3">
              {approvedMinutes ? (
                <button
                  onClick={handleOpenGrantedApp}
                  className="w-full py-3.5 rounded-2xl bg-gradient-to-r from-emerald-500 to-cyan-500 hover:from-emerald-400 hover:to-cyan-400 text-slate-950 font-black uppercase tracking-wider text-xs flex items-center justify-center gap-2 shadow-lg shadow-emerald-500/20"
                >
                  <Unlock className="w-4 h-4" />
                  <span>Open {appName} ({approvedMinutes}m Pass)</span>
                  <ExternalLink className="w-3.5 h-3.5" />
                </button>
              ) : (
                <>
                  {/* Quick Reason Chips */}
                  <div className="flex gap-1.5 overflow-x-auto no-scrollbar pb-0.5">
                    {quickPrompts.map((q) => (
                      <button
                        key={q}
                        onClick={() => handleSend(q)}
                        disabled={isThinking}
                        className="flex-shrink-0 text-[11px] px-3 py-1.5 rounded-full bg-slate-900 hover:bg-slate-800 border border-slate-800 text-slate-300 transition-colors"
                      >
                        {q}
                      </button>
                    ))}
                  </div>

                  {/* Chat Input */}
                  <form
                    onSubmit={(e) => {
                      e.preventDefault();
                      handleSend();
                    }}
                    className="flex items-center gap-2"
                  >
                    <input
                      type="text"
                      value={input}
                      onChange={(e) => setInput(e.target.value)}
                      placeholder={`Tell Gatekeeper why you need ${appName}...`}
                      className="flex-1 bg-slate-900 border border-slate-800 focus:border-cyan-500/50 rounded-2xl px-4 py-3 text-sm text-white placeholder-slate-500 focus:outline-none"
                    />
                    <button
                      type="submit"
                      disabled={!input.trim() || isThinking}
                      className="p-3.5 rounded-2xl bg-blue-600 hover:bg-blue-500 disabled:opacity-40 text-white transition-colors"
                      aria-label="Send message"
                    >
                      <Send className="w-4 h-4" />
                    </button>
                  </form>

                  {/* Direct Vault Spend Row */}
                  <div className="flex items-center justify-between pt-1 border-t border-slate-800/60">
                    <span className="text-[11px] text-slate-400 flex items-center gap-1.5">
                      <Clock className="w-3.5 h-3.5 text-emerald-400" />
                      Or spend Vault Time ({vaultBalance}m)
                    </span>
                    <div className="flex items-center gap-2">
                      <button
                        onClick={() => handleSpendVault(5)}
                        disabled={vaultBalance < 5}
                        className="px-3 py-1.5 rounded-xl text-[11px] font-bold bg-emerald-500/15 hover:bg-emerald-500/25 text-emerald-300 border border-emerald-500/25 disabled:opacity-40 disabled:cursor-not-allowed"
                      >
                        -5m Unlock
                      </button>
                      <button
                        onClick={() => handleSpendVault(15)}
                        disabled={vaultBalance < 15}
                        className="px-3 py-1.5 rounded-xl text-[11px] font-bold bg-cyan-500/15 hover:bg-cyan-500/25 text-cyan-300 border border-cyan-500/25 disabled:opacity-40 disabled:cursor-not-allowed"
                      >
                        -15m Unlock
                      </button>
                    </div>
                  </div>
                </>
              )}
            </div>
          </motion.div>
        </motion.div>
      )}
    </AnimatePresence>
  );
};
