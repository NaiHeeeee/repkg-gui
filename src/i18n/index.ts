import { ref, watchEffect } from 'vue';
import enUS from './locales/en-US.json';
import jaJP from './locales/ja-JP.json';
import zhCN from './locales/zh-CN.json';
import zhTW from './locales/zh-TW.json';

const translations = { 'zh-CN': zhCN, 'zh-TW': zhTW, 'en-US': enUS, 'ja-JP': jaJP };
export type Language = keyof typeof translations;
export type TranslationParams = Record<string, string | number>;

type DotKey<T, Prefix extends string = ''> = {
  [K in keyof T & string]: T[K] extends Record<string, unknown>
    ? DotKey<T[K], `${Prefix}${K}.`>
    : `${Prefix}${K}`;
}[keyof T & string];

export type TranslationKey = DotKey<typeof zhCN>;

export const languages = [
  { code: 'zh-CN', name: '简体中文' },
  { code: 'zh-TW', name: '繁體中文' },
  { code: 'en-US', name: 'English' },
  { code: 'ja-JP', name: '日本語' }
] as const;

export function isLanguage(value: unknown): value is Language {
  return typeof value === 'string' && Object.hasOwn(translations, value);
}

export function detectLanguage(): Language {
  if (typeof navigator === 'undefined') return 'zh-CN';
  const candidates = navigator.languages?.length ? navigator.languages : [navigator.language];
  for (const raw of candidates) {
    const code = raw?.toLowerCase();
    if (!code) continue;
    if (code === 'zh-tw' || code === 'zh-hk' || code === 'zh-mo' || code.includes('hant')) return 'zh-TW';
    if (code.startsWith('zh')) return 'zh-CN';
    if (code.startsWith('ja')) return 'ja-JP';
    if (code.startsWith('en')) return 'en-US';
  }
  return 'en-US';
}

export const language = ref<Language>(detectLanguage());

export function setLanguage(value: string) {
  const supported = languages.find(item => item.code === value);
  language.value = supported?.code ?? 'en-US';
}

function lookup(locale: Language, key: string): string | undefined {
  const value = key.split('.').reduce<unknown>((entry, part) => {
    if (entry && typeof entry === 'object' && Object.hasOwn(entry, part)) {
      return (entry as Record<string, unknown>)[part];
    }
  }, translations[locale]);
  return typeof value === 'string' ? value : undefined;
}

export function t(key: TranslationKey, params: TranslationParams = {}): string {
  const value = lookup(language.value, key) ?? lookup('en-US', key);
  return value
    ? value.replace(/\{(\w+)\}/g, (match, param: string) => String(params[param] ?? match))
    : key;
}

watchEffect(() => {
  document.documentElement.lang = language.value;
  document.title = t('title.main');
});
