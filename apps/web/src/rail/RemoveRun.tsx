import { type InfiniteData, useMutation, useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef } from 'react';
import { useMatch, useNavigate } from 'react-router';
import { hideRun } from '../api/client';
import type { RunPage, RunSummary } from '../api/types';
import ui from '../shared/ui.module.css';
import styles from './RemoveRun.module.css';

/**
 * Asks before taking a run off the list (`DELETE /runs/{id}`: hidden, its record kept). A native
 * modal <dialog>: the browser makes the page inert, keeps focus inside, closes on Esc (and on a
 * click outside, where `closedby` is supported) and gives focus back to the ×. Cancel comes
 * first, so opening focuses it and Enter never removes by accident. (React's `autoFocus` would
 * focus it once, on mount, while the dialog is still closed.) The dialog stays open until the API has answered.
 */
export function RemoveRun({ run, onClose }: { run: RunSummary | null; onClose: () => void }) {
  const dialog = useRef<HTMLDialogElement>(null);
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const open = useMatch('/runs/:id')?.params.id;
  const remove = useMutation({
    mutationFn: hideRun,
    onSuccess: (_, id) => {
      queryClient.setQueryData<InfiniteData<RunPage>>(['runs'], (data) =>
        data
          ? {
              ...data,
              pages: data.pages.map((page) => ({
                ...page,
                items: page.items.filter((item) => item.id !== id),
              })),
            }
          : data,
      );
      void queryClient.invalidateQueries({ queryKey: ['runs'] });
      dialog.current?.close();
      if (open === id) void navigate('/');
    },
  });
  const { reset } = remove;

  useEffect(() => {
    if (run) {
      reset();
      dialog.current?.showModal();
    }
  }, [run, reset]);

  return (
    <dialog
      ref={dialog}
      className={`${ui.panel} ${styles.dialog}`}
      aria-labelledby="remove-run-title"
      closedby="any"
      onClose={onClose}
    >
      <h1 id="remove-run-title" className={styles.title}>
        Remove this run?
      </h1>
      <p className={styles.question}>{run?.question}</p>
      <p className={styles.note}>It leaves the list. Its record is kept.</p>
      {remove.isError && (
        <p className={styles.error} role="alert">
          {remove.error.message}
        </p>
      )}
      <div className={styles.actions}>
        <button
          type="button"
          className={ui.button}
          onClick={() => {
            dialog.current?.close();
          }}
        >
          CANCEL
        </button>
        <button
          type="button"
          className={`${ui.button} ${styles.remove}`}
          disabled={remove.isPending || !run}
          onClick={() => {
            if (run) remove.mutate(run.id);
          }}
        >
          {remove.isPending ? 'REMOVING…' : 'REMOVE'}
        </button>
      </div>
    </dialog>
  );
}
