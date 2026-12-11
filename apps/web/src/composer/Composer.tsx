import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState, type KeyboardEvent, type SubmitEvent } from 'react';
import { useNavigate } from 'react-router';
import { ApiError, askQuestion } from '../api/client';
import styles from './Composer.module.css';
import { useThread } from '../app/thread';

const MAX = 2000; // the contract's limit

/** The question box's id: "+ new" puts the cursor in it. */
export const QUESTION_ID = 'question';

/**
 * The question box, fixed at the bottom. Enter asks, Shift+Enter adds a line. Each question gets
 * its own idempotency key, kept across the mutation's retry, so a retried POST can't start a
 * second run.
 */
export function Composer() {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const thread = useThread();
  const [text, setText] = useState('');
  const [invalid, setInvalid] = useState<string | null>(null);
  const ask = useMutation({
    mutationFn: ({ question, key }: { question: string; key: string }) =>
      askQuestion(question, key),
    // One more try after a network failure or a 5xx; a refused question (4xx) won't change.
    retry: (failures, error) => failures < 1 && !(error instanceof ApiError && error.status < 500),
    onSuccess: async (run) => {
      setText('');
      void queryClient.invalidateQueries({ queryKey: ['runs'] }); // the new run tops the list
      thread.add(run.id);
      await navigate(`/runs/${run.id}`);
    },
  });

  const submit = (event?: SubmitEvent<HTMLFormElement>) => {
    event?.preventDefault();
    const question = text.trim();
    if (!question) {
      setInvalid('Type a question first');
      return;
    }
    if (question.length > MAX) {
      setInvalid(`Keep it under ${MAX} characters`);
      return;
    }
    ask.mutate({ question, key: crypto.randomUUID() });
  };

  const onKeyDown = (event: KeyboardEvent<HTMLTextAreaElement>) => {
    if (event.key === 'Enter' && !event.shiftKey && !event.nativeEvent.isComposing) {
      event.preventDefault();
      submit();
    }
  };

  const error = invalid ?? (ask.error ? ask.error.message : null);
  return (
    <form className={styles.composer} onSubmit={submit} aria-label="Ask the research agent">
      {error && (
        <p className={styles.error} role="alert">
          {error}
        </p>
      )}
      <textarea
        id={QUESTION_ID}
        className={styles.input}
        rows={1}
        value={text}
        placeholder="Ask about a US stock: KO's max drawdown in 2022?"
        aria-label="Your question"
        onChange={(event) => {
          setText(event.target.value);
          setInvalid(null);
        }}
        onKeyDown={onKeyDown}
      />
      <span className={styles.hint}>⏎ ask · ⇧⏎ new line</span>
      <button type="submit" className={styles.ask} disabled={ask.isPending}>
        {ask.isPending ? 'ASKING…' : 'ASK ▸'}
      </button>
    </form>
  );
}
