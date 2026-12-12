import { useState } from 'react';
import { AssistantWidget } from './assistant/AssistantWidget';
import { LandingPage } from './landing/LandingPage';

export function App() {
  // Lifted here because the hero button on the page and the bubble in the widget both open it.
  const [open, setOpen] = useState(false);
  return (
    <>
      <LandingPage onAskAssistant={() => setOpen(true)} />
      <AssistantWidget open={open} onOpenChange={setOpen} />
    </>
  );
}
