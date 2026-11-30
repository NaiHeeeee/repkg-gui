import { nextTick, shallowRef } from 'vue';
import type { TranslationKey } from '../i18n';

interface Notification {
  message: string;
  titleKey: TranslationKey;
  duration: number;
  action?: { labelKey: TranslationKey; run: () => void };
  finish: () => void;
}

export const notification = shallowRef<Notification>();
let queue = Promise.resolve();

export function notify(
  message: string,
  { titleKey = 'messages.notification_title', duration = 0, action }: {
    titleKey?: TranslationKey;
    duration?: number;
    action?: Notification['action'];
  } = {}
) {
  queue = queue.then(() => new Promise<void>(resolve => {
    const item: Notification = {
      message, titleKey, duration, action,
      finish() {
        if (notification.value !== item) return;
        notification.value = undefined;
        void nextTick(resolve);
      }
    };
    notification.value = item;
  }));
  return queue;
}
