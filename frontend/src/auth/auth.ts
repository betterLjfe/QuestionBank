const SESSION_KEY = 'question-admin.session';

export const getSession = () => localStorage.getItem(SESSION_KEY);
export const saveSession = (token: string) => localStorage.setItem(SESSION_KEY, token);
export const clearSession = () => localStorage.removeItem(SESSION_KEY);

export const redirectToLogin = () => {
  clearSession();
  location.replace('/login');
};
