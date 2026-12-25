import { useMutation, useQuery, useQueryClient, type QueryKey } from '@tanstack/react-query';
import { notifications } from '@mantine/notifications';
import { api, ApiError } from './client';

/** GET {@code path} (skipped while path is null). */
export function useApi<T>(key: QueryKey, path: string | null) {
  return useQuery<T, ApiError>({ queryKey: key, queryFn: () => api<T>(path as string), enabled: path !== null });
}

export interface ActionOptions<R> {
  /** Queries to reload after success, and after a STALE_VERSION conflict. */
  invalidate?: QueryKey[];
  /** Toast after success, named after the action ("Published"). */
  success?: string | ((result: R) => string);
}

/**
 * A write. While it runs, {@code isPending} is true so buttons can be disabled. A STALE_VERSION conflict reloads
 * the data and says so; every other error stays on {@code error} for the screen to show next to the action.
 */
export function useAction<V, R = unknown>(fn: (vars: V) => Promise<R>, opts: ActionOptions<R> = {}) {
  const qc = useQueryClient();
  const reload = () => Promise.all((opts.invalidate ?? []).map((k) => qc.invalidateQueries({ queryKey: k })));
  return useMutation<R, ApiError, V>({
    mutationFn: fn,
    onSuccess: async (result) => {
      await reload();
      if (opts.success) {
        const message = typeof opts.success === 'function' ? opts.success(result) : opts.success;
        notifications.show({ message, color: 'teal' });
      }
    },
    onError: async (err) => {
      if (err instanceof ApiError && err.code === 'STALE_VERSION') {
        notifications.show({ color: 'marigold', title: 'Someone else changed this', message: 'It has been reloaded. Check it and try again.' });
        await reload();
      }
    },
  });
}

export { api };
