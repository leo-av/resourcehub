import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { AppShellView } from './api/logic/gui/AppShellView.tsx';
import { XF } from './XF.ts';
import './index.css';

XF.init();

const container = document.getElementById('root');
if (container) {
  createRoot(container).render(
    <StrictMode>
      <AppShellView />
    </StrictMode>
  );
}
