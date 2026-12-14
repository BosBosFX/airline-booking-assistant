import { Capabilities } from './Capabilities';
import { DemoNotice } from './DemoNotice';
import { DemoStrip } from './DemoStrip';
import { Destinations } from './Destinations';
import { Hero } from './Hero';
import { HowItWorks } from './HowItWorks';
import { SiteFooter } from './SiteFooter';
import { SiteHeader } from './SiteHeader';
import { SkipLink } from './SkipLink';

interface Props {
  // Every call to action calls this; the text, when given, is put in the widget's textarea but
  // never sent (docs/ui.md section 13.6).
  onAskAssistant: (prefill?: string) => void;
}

// Static page. There is no booking form: the assistant does everything (ADR 0007).
export function LandingPage({ onAskAssistant }: Props) {
  return (
    <>
      <SkipLink />
      <header>
        <DemoStrip />
        <SiteHeader onAskAssistant={() => onAskAssistant()} />
      </header>
      <main id="main" tabIndex={-1}>
        <Hero onAskAssistant={onAskAssistant} />
        <Capabilities onAskAssistant={onAskAssistant} />
        <HowItWorks />
        <Destinations onAskAssistant={onAskAssistant} />
        <DemoNotice />
      </main>
      <SiteFooter />
    </>
  );
}
