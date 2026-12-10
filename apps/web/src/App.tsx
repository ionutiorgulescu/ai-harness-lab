import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { useState } from 'react';
import { BrowserRouter } from 'react-router';
import { Console } from './Console';
import { ThreadProvider } from './runs/thread';

/** Server state (TanStack Query), the conversation and the router around the console. */
export function App() {
  const [queryClient] = useState(
    () => new QueryClient({ defaultOptions: { queries: { retry: 1, staleTime: 1000 } } }),
  );
  return (
    <QueryClientProvider client={queryClient}>
      <ThreadProvider>
        <BrowserRouter>
          <Console />
        </BrowserRouter>
      </ThreadProvider>
    </QueryClientProvider>
  );
}
