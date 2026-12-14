import { useState } from 'react';
import { AssistantWidget } from './assistant/AssistantWidget';
import type { Prefill } from './assistant/AssistantWidget';
import { LandingPage } from './landing/LandingPage';

export function App() {
  // Lifted here because the buttons on the page and the bubble in the widget all open it.
  const [open, setOpen] = useState(false);
  // The id changes on every call to action, so the same text works twice in a row.
  const [prefill, setPrefill] = useState<Prefill | null>(null);

  const askAssistant = (text?: string) => {
    setOpen(true);
    setPrefill((previous) => ({ id: (previous?.id ?? 0) + 1, text }));
  };

  return (
    <>
      <LandingPage onAskAssistant={askAssistant} />
      <AssistantWidget open={open} onOpenChange={setOpen} prefill={prefill} />
    </>
  );
}
