import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { BackOfficeShellView } from './api/logic/gui/BackOfficeShellView.tsx';
import { XF } from './XF.ts';
import './index.css';

XF.init();

const container = document.getElementById('root');
if (container) {
  createRoot(container).render(
    <StrictMode>
      <BackOfficeShellView />
    </StrictMode>
  );
}
