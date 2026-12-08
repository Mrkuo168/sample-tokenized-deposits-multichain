import { useMutation, useQuery, useQueryClient } from '@tanstack/vue-query';
import { computed, type MaybeRefOrGetter, toValue } from 'vue';
import { api } from './api';
import type { Chain } from './types';

export const useTokenInfo = (chain: MaybeRefOrGetter<Chain>) =>
  useQuery({
    queryKey: ['tokenInfo', chain],
    queryFn: () => api.tokenInfo(toValue(chain)),
    refetchInterval: 30_000,
  });

export const useBalance = (chain: MaybeRefOrGetter<Chain>, account: MaybeRefOrGetter<string>) =>
  useQuery({
    queryKey: ['balance', chain, account],
    queryFn: () => api.balance(toValue(chain), toValue(account)),
    enabled: computed(() => !!toValue(account)),
    refetchInterval: 5_000,
  });

export const useIsExecuted = (chain: MaybeRefOrGetter<Chain>, id: MaybeRefOrGetter<string>) =>
  useQuery({
    queryKey: ['executed', chain, id],
    queryFn: () => api.isExecuted(toValue(chain), toValue(id)),
    enabled: computed(() => /^0x[0-9a-fA-F]{64}$/.test(toValue(id))),
    refetchInterval: 10_000,
  });

export const useBlockNumber = (chain: MaybeRefOrGetter<Chain>) =>
  useQuery({
    queryKey: ['blockNumber', chain],
    queryFn: () => api.blockNumber(toValue(chain)),
    refetchInterval: 5_000,
  });

export const useFxRate = () =>
  useQuery({ queryKey: ['fxRate'], queryFn: () => api.getFxRate(), refetchInterval: 60_000 });

export const useInstructions = (status: MaybeRefOrGetter<string>) =>
  useQuery({
    queryKey: ['instructions', status],
    queryFn: () => api.getInstructions(toValue(status) || undefined),
    refetchInterval: 10_000,
  });

export const useInstruction = (id: MaybeRefOrGetter<string>) =>
  useQuery({
    queryKey: ['instruction', id],
    queryFn: () => api.getInstruction(toValue(id)),
    enabled: computed(() => !!toValue(id)),
    refetchInterval: 2_000,
  });

function useInvalidating<TArgs, TResult>(fn: (args: TArgs) => Promise<TResult>) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: fn,
    onSuccess: () => {
      client.invalidateQueries({ queryKey: ['tokenInfo'] });
      client.invalidateQueries({ queryKey: ['balance'] });
      client.invalidateQueries({ queryKey: ['instructions'] });
    },
  });
}

export const useMint = () => useInvalidating(api.mint);
export const useRedeem = () => useInvalidating(api.redeem);
