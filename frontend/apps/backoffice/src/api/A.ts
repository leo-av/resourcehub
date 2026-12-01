let mounted = false;

export const A = {
  init(): void {
    mounted = true;
  },

  terminate(): void {
    mounted = false;
  },

  isMounted(): boolean {
    return mounted;
  },
};
