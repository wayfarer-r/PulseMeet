/** @type {import('tailwindcss').Config} */
export default {
  content: ['./index.html', './src/**/*.{vue,js,ts,jsx,tsx}'],
  theme: {
    extend: {
      fontFamily: {
        sans: [
          '"Plus Jakarta Sans"',
          '"Noto Sans SC"',
          '"PingFang SC"',
          '"Microsoft YaHei"',
          'system-ui',
          'sans-serif'
        ]
      },
      colors: {
        brand: {
          sky: '#0EA5E9',
          teal: '#0D9488',
          deep: '#0284C7',
          ink: '#0F172A'
        }
      },
      boxShadow: {
        glass: '0 10px 30px -12px rgba(15, 23, 42, 0.08), 0 1px 3px rgba(15, 23, 42, 0.04)',
        'glass-hover': '0 16px 36px -12px rgba(14, 165, 233, 0.16), 0 2px 6px rgba(15, 23, 42, 0.05)'
      }
    }
  },
  plugins: []
}
