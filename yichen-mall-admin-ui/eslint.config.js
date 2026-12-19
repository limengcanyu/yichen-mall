import js from '@eslint/js'
import globals from 'globals'
import vue from 'eslint-plugin-vue'
import tseslint from 'typescript-eslint'
import prettier from 'eslint-config-prettier'

export default tseslint.config(
  // 全局忽略
  { ignores: ['dist/**', 'node_modules/**'] },
  // JS / TS 基础规则
  js.configs.recommended,
  ...tseslint.configs.recommended,
  // Vue 3 规则
  ...vue.configs['flat/recommended'],
  {
    files: ['**/*.vue'],
    languageOptions: {
      parserOptions: {
        parser: tseslint.parser,
        extraFileExtensions: ['.vue'],
      },
    },
  },
  // 类型声明样板文件（Vite 客户端引用、Vue SFC 声明）允许空对象类型
  {
    files: ['**/*.d.ts'],
    rules: {
      '@typescript-eslint/no-empty-object-type': 'off',
    },
  },
  {
    languageOptions: {
      ecmaVersion: 'latest',
      globals: {
        ...globals.browser,
        // 由 vite.config.ts 的 define 注入（见 src/env.d.ts）
        __APP_VERSION__: 'readonly',
      },
    },
    rules: {
      // 项目用 Home / Mine 等单文件组件名，关闭多词要求
      'vue/multi-word-component-names': 'off',
      // 现有代码用 any 承载后端动态结构，逐步收紧
      '@typescript-eslint/no-explicit-any': 'off',
      '@typescript-eslint/no-unused-vars': ['error', { argsIgnorePattern: '^_' }],
    },
  },
  // 关闭与 Prettier 冲突的格式规则，必须放最后
  prettier,
)
