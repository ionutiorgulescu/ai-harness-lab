import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { useState } from 'react';
import { BrowserRouter, Route, Routes } from 'react-router';
import { Composer } from './runs/Composer';
import { HomePage } from './runs/HomePage';
import { RunPage } from './runs/RunPage';
import { ThreadProvider } from './runs/thread';

/** Routes, server state (TanStack Query) and the conversation; the question box on every page. */
export function App() {
  const [queryClient] = useState(
    () => new QueryClient({ defaultOptions: { queries: { retry: 1, staleTime: 1000 } } }),
  );
  return (
    <QueryClientProvider client={queryClient}>
      <ThreadProvider>
        <BrowserRouter>
          <Routes>
            <Route path="/" element={<HomePage />} />
            <Route path="/runs/:id" element={<RunPage />} />
          </Routes>
          <Composer />
        </BrowserRouter>
      </ThreadProvider>
    </QueryClientProvider>
  );
}
