import { createContext, ReactNode, useCallback, useContext, useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';

/**
 * Friendly replacements for the browser's confirm() and for silent saves:
 * a large, readable dialog and a short "Saved ✓" toast.
 */
interface UiApi {
  confirm(message: string, options?: { danger?: boolean; confirmLabel?: string }): Promise<boolean>;
  toast(message: string, kind?: 'ok' | 'error'): void;
}

const Ctx = createContext<UiApi>(null as any);
export const useUi = () => useContext(Ctx);

export function UiProvider({ children }: { children: ReactNode }) {
  const { t } = useTranslation();
  const [dialog, setDialog] = useState<{ message: string; danger?: boolean; confirmLabel?: string; resolve: (v: boolean) => void } | null>(null);
  const [toast, setToast] = useState<{ message: string; kind: 'ok' | 'error'; id: number } | null>(null);
  const confirmBtn = useRef<HTMLButtonElement>(null);

  const confirm = useCallback<UiApi['confirm']>(
    (message, options) => new Promise((resolve) => setDialog({ message, ...options, resolve })),
    [],
  );
  const showToast = useCallback<UiApi['toast']>((message, kind = 'ok') => setToast({ message, kind, id: Date.now() }), []);

  useEffect(() => {
    if (!toast) return;
    const id = setTimeout(() => setToast(null), 2600);
    return () => clearTimeout(id);
  }, [toast]);

  useEffect(() => {
    if (dialog) confirmBtn.current?.focus();
  }, [dialog]);

  const close = (v: boolean) => {
    dialog?.resolve(v);
    setDialog(null);
  };

  return (
    <Ctx.Provider value={{ confirm, toast: showToast }}>
      {children}
      {dialog && (
        <div className="modal-backdrop" role="presentation" onClick={() => close(false)}>
          <div className="modal" role="alertdialog" aria-modal="true" onClick={(e) => e.stopPropagation()} onKeyDown={(e) => e.key === 'Escape' && close(false)}>
            <p className="modal-text">{dialog.message}</p>
            <div className="modal-actions">
              <button ref={confirmBtn} className={dialog.danger ? 'btn danger-solid big' : 'btn primary big'} onClick={() => close(true)}>
                {dialog.confirmLabel ?? t('common.yes')}
              </button>
              <button className="btn big" onClick={() => close(false)}>
                {t('common.cancel')}
              </button>
            </div>
          </div>
        </div>
      )}
      {toast && (
        <div key={toast.id} className={`toast ${toast.kind}`} role="status" aria-live="polite">
          {toast.message}
        </div>
      )}
    </Ctx.Provider>
  );
}
