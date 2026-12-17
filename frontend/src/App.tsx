import { useState, useEffect, useRef, useCallback } from 'react'
import { googleLogout } from '@react-oauth/google'
import LoginPage from './components/LoginPage/LoginPage'
import ForgotPasswordPage from './components/ForgotPasswordPage/ForgotPasswordPage'
import SignupPage from './components/SignupPage/SignupPage'
import HomePage from './components/HomePage/HomePage'
import ProductsPage from './components/ProductsPage/ProductsPage'
import ProductDetailPage from './components/ProductsPage/ProductDetailPage';
import AboutPage from './components/AboutPage/AboutPage';
import ServicesPage from './components/ServicesPage/ServicesPage';
import CartPage from './components/CartPage/CartPage';
import FavoritesPage from './components/FavoritesPage/FavoritesPage';
import ContactPage from './components/ContactPage/ContactPage';
import Navbar from './components/Navbar/Navbar';
import AdminPage from './components/AdminPage/AdminPage';
import AdminLoginPage from './components/AdminPage/AdminLoginPage';
import ProfilePage from './components/ProfilePage/ProfilePage';
import MyOrdersPage, { type Order } from './components/MyOrdersPage/MyOrdersPage';
import { useModal } from './context/ModalContext';
import api, { prewarmServer } from './api/api';
import './App.css'

const readSessionJson = <T,>(key: string, fallback: T): T => {
  try {
    const raw = sessionStorage.getItem(key);
    return raw ? (JSON.parse(raw) as T) : fallback;
  } catch {
    sessionStorage.removeItem(key);
    return fallback;
  }
};

const readLocalJson = <T,>(key: string, fallback: T): T => {
  try {
    const raw = localStorage.getItem(key);
    return raw ? (JSON.parse(raw) as T) : fallback;
  } catch {
    localStorage.removeItem(key);
    return fallback;
  }
};

interface ApiOrderItemDto {
  productId: number;
  productName: string;
  price: number;
  productImageUrl?: string;
}

interface ApiOrderDto {
  id: number | string;
  orderDate: string;
  totalAmount: number;
  status: string;
  paymentMethod?: string;
  userEmail: string;
  items?: ApiOrderItemDto[];
}

interface CheckoutShippingDetails {
  shippingAddress: string;
  city: string;
  state: string;
  postalCode: string;
  country: string;
  phoneNumber: string;
}

interface ApiErrorPayload {
  message?: string;
  validationErrors?: Record<string, unknown>;
}

const mapApiProduct = (p: any) => {
  const urls = typeof p.imageUrl === 'string'
    ? p.imageUrl.split(',').map((u: string) => u.trim()).filter(Boolean)
    : [];
  const rawPrice = p.price;
  const formattedPrice = typeof rawPrice === 'number'
    ? `₹${rawPrice}`
    : (typeof rawPrice === 'string' && rawPrice.startsWith('₹') ? rawPrice : `₹${rawPrice || 0}`);

  return {
    ...p,
    img: urls[0] || '',
    imageUrl: urls.join(','),
    price: formattedPrice,
    sub: p.description ? (p.description.length > 50 ? p.description.substring(0, 50) + '...' : p.description) : '',
    inStock: (p.stock ?? 0) > 0,
    images: urls
  };
};

interface WarrantyInfo {
  icon: string;
  title: string;
  desc: string;
}

interface Product {
  id: number;
  img: string;
  imageUrl: string;
  brand?: string;
  images?: string[];
  warranty?: WarrantyInfo[];
  name: string;
  price: string;
  sub: string;
  category: string;
  inStock?: boolean;
  shippingTax?: number;
  gst?: number;
}

interface CartItem extends Product {
  quantity: number;
}

type View = 'login' | 'signup' | 'home' | 'products' | 'services' | 'about' | 'cart' | 'favorites' | 'contact' | 'product-detail' | 'admin' | 'profile' | 'orders' | 'forgot-password';

function App() {
  const { showConfirm } = useModal();
  const [products, setProducts] = useState<any[]>(() => {
    const cached = readLocalJson<any[]>('appProductsCache', []);
    return Array.isArray(cached) ? cached : [];
  });
  const [productsLoading, setProductsLoading] = useState(false);
  const [productsError, setProductsError] = useState<string | null>(null);
  const [ordersLoading, setOrdersLoading] = useState(false);
  const [isPlacingOrder, setIsPlacingOrder] = useState(false);
  const isPlacingOrderRef = useRef(false);
  const checkoutOrderKeyRef = useRef<string | null>(null);
  const productsFetchPromiseRef = useRef<Promise<void> | null>(null);

  const fetchProducts = useCallback(async (background: boolean = false) => {
    if (productsFetchPromiseRef.current) {
      return productsFetchPromiseRef.current;
    }

    if (!background) {
      setProductsLoading(true);
    }
    setProductsError(null);

    const requestPromise = (async () => {
      try {
        const response = await api.get('/user/products');
        const list = Array.isArray(response.data) ? response.data : [];
        const mapped = list.map(mapApiProduct);
        setProducts(mapped);
        try {
          localStorage.setItem('appProductsCache', JSON.stringify(mapped));
        } catch {
          // Ignore storage quota errors
        }
      } catch (err) {
        console.error("Failed to fetch products:", err);
        setProductsError("Unable to load products right now. The server may still be waking up.");
      } finally {
        setProductsLoading(false);
        productsFetchPromiseRef.current = null;
      }
    })();

    productsFetchPromiseRef.current = requestPromise;
    return requestPromise;
  }, []);

  useEffect(() => {
    prewarmServer();
  }, []);

  useEffect(() => {
    const handleVisibility = () => {
      if (document.visibilityState === 'visible') {
        prewarmServer();
      }
    };
    document.addEventListener('visibilitychange', handleVisibility);
    return () => document.removeEventListener('visibilitychange', handleVisibility);
  }, []);

  const hasFetchedProductsOnContentRef = useRef(false);
  const productsCountRef = useRef(products.length);

  useEffect(() => {
    productsCountRef.current = products.length;
    sessionStorage.setItem('appProducts', JSON.stringify(products));
    if (products.length > 0) {
      try {
        localStorage.setItem('appProductsCache', JSON.stringify(products));
      } catch {
        // Ignore storage quota errors
      }
    }
  }, [products]);

  const [view, setView] = useState<View>(() => {
    let path = window.location.pathname.replace(/^\//, '');
    if (path === 'product_detail') {
      path = 'product-detail';
    }

    if (path === '') {
      return 'home';
    }
    const validViews: View[] = [
      'login', 'signup', 'home', 'products', 'services', 'about', 
      'cart', 'favorites', 'contact', 'product-detail', 'admin', 
      'profile', 'orders', 'forgot-password'
    ];
    if (validViews.includes(path as View)) {
      const savedUser = sessionStorage.getItem('currentUser');
      const protectedViews: View[] = ['profile', 'orders'];
      if (!savedUser && protectedViews.includes(path as View)) {
        return 'login';
      }
      return path as View;
    }
    const savedView = sessionStorage.getItem('currentView');
    return (savedView as View) || 'home';
  });

  const [selectedProductId, setSelectedProductId] = useState<number | null>(() => {
    const savedProductId = sessionStorage.getItem('selectedProductId');
    return savedProductId ? parseInt(savedProductId, 10) : null;
  });

  const [currentUser, setCurrentUser] = useState<any>(() => {
    return readSessionJson<any>('currentUser', null);
  });

  useEffect(() => {
    if (currentUser) {
      sessionStorage.setItem('currentUser', JSON.stringify(currentUser));
    } else {
      sessionStorage.removeItem('currentUser');
    }
  }, [currentUser]);

  const [isAdminLoggedIn, setIsAdminLoggedIn] = useState<boolean>(() => {
    const savedUser = readSessionJson<any>('currentUser', null);
    const roleUpper = savedUser?.role ? String(savedUser.role).toUpperCase() : '';
    if (roleUpper === 'ROLE_ADMIN' || roleUpper === 'ADMIN') return true;
    return false;
  });

  useEffect(() => {
    sessionStorage.setItem('isAdminLoggedIn', String(isAdminLoggedIn));
  }, [isAdminLoggedIn]);

  useEffect(() => {
    const roleUpper = currentUser?.role ? String(currentUser.role).toUpperCase() : '';
    const isAdmin = roleUpper === 'ROLE_ADMIN' || roleUpper === 'ADMIN';
    setIsAdminLoggedIn(isAdmin);
  }, [currentUser]);

  useEffect(() => {
    const handleUnauthorized = () => {
      setCurrentUser(null);
      setIsAdminLoggedIn(false);
    };
    window.addEventListener('auth:unauthorized', handleUnauthorized);
    return () => window.removeEventListener('auth:unauthorized', handleUnauthorized);
  }, []);

  useEffect(() => {
    const isAuthView = view === 'login' || view === 'signup' || view === 'forgot-password';
    if (isAuthView) {
      return;
    }
    if (!hasFetchedProductsOnContentRef.current || view === 'products' || view === 'product-detail') {
      hasFetchedProductsOnContentRef.current = true;
      fetchProducts(productsCountRef.current > 0);
    }
  }, [view, fetchProducts]);

  useEffect(() => {
    if (selectedProductId !== null) {
      sessionStorage.setItem('selectedProductId', selectedProductId.toString());
    } else {
      sessionStorage.removeItem('selectedProductId');
    }
  }, [selectedProductId]);

  const [cart, setCart] = useState<CartItem[]>(() => {
    const parsed = readSessionJson<any[]>('appCart', []);
    return Array.isArray(parsed)
      ? parsed.map((item: any) => ({
          ...item,
          quantity: item.quantity || 1
        }))
      : [];
  });

  const [buyNowItem, setBuyNowItem] = useState<CartItem | null>(() => {
    return readSessionJson<CartItem | null>('appBuyNowItem', null);
  });

  useEffect(() => {
    if (buyNowItem) {
      sessionStorage.setItem('appBuyNowItem', JSON.stringify(buyNowItem));
    } else {
      sessionStorage.removeItem('appBuyNowItem');
    }
  }, [buyNowItem]);

  useEffect(() => {
    if (view !== 'cart') {
      setBuyNowItem(null);
    }
  }, [view]);

  useEffect(() => {
    checkoutOrderKeyRef.current = null;
  }, [cart, buyNowItem]);

  const [favorites, setFavorites] = useState<Product[]>(() => {
    const parsed = readSessionJson<Product[]>('appFavorites', []);
    return Array.isArray(parsed) ? parsed : [];
  });

  const [orders, setOrders] = useState<Order[]>(() => {
    const parsed = readSessionJson<Order[]>('appOrders', []);
    return Array.isArray(parsed) ? parsed : [];
  });

  useEffect(() => {
    sessionStorage.setItem('currentView', view);
    window.scrollTo({ top: 0, behavior: 'smooth' });
    
    // Sync URL pathname with view for browser history support
    const targetPath = `/${view}`;
    if (window.location.pathname !== targetPath) {
      window.history.pushState({ view }, '', targetPath);
    }
  }, [view]);

  useEffect(() => {
    const handlePopState = (event: PopStateEvent) => {
      // Direct force-to-home logic for main sub-pages
      const mainSubPages = ['products', 'services', 'about', 'contact', 'product-detail'];
      
      if (view === 'product-detail') {
        setView('products');
        window.history.pushState({ view: 'products' }, '', '/products');
      } else if (mainSubPages.includes(view)) {
        // If we were on a main sub-page, always go back to home
        setView('home');
        window.history.pushState({ view: 'home' }, '', '/home');
      } else if (event.state && event.state.view) {
        // Otherwise (like for Cart/Favorites), respect the history
        setView(event.state.view);
      } else {
        let path = window.location.pathname.replace(/^\//, '');
        if (path === 'product_detail') {
          path = 'product-detail';
        }
        const validViews: View[] = [
          'login', 'signup', 'home', 'products', 'services', 'about', 
          'cart', 'favorites', 'contact', 'product-detail', 'admin', 
          'profile', 'orders', 'forgot-password'
        ];
        if (validViews.includes(path as View)) {
          setView(path as View);
        }
      }
    };

    window.addEventListener('popstate', handlePopState);
    return () => window.removeEventListener('popstate', handlePopState);
  }, [view]);


  useEffect(() => {
    sessionStorage.setItem('appCart', JSON.stringify(cart));
  }, [cart]);

  useEffect(() => {
    sessionStorage.setItem('appFavorites', JSON.stringify(favorites));
  }, [favorites]);

  useEffect(() => {
    sessionStorage.setItem('appOrders', JSON.stringify(orders));
  }, [orders]);

  const toggleToSignup = () => setView('signup')
  const toggleToLogin = () => setView('login')
  const handleLoginSuccess = (user: any = null) => {
    if (user) {
      sessionStorage.setItem('currentUser', JSON.stringify(user));
      setCurrentUser(user);
      const roleUpper = user?.role ? String(user.role).toUpperCase() : '';
      const isAdmin = roleUpper === 'ROLE_ADMIN' || roleUpper === 'ADMIN';
      sessionStorage.setItem('isAdminLoggedIn', String(isAdmin));
      setIsAdminLoggedIn(isAdmin);
    }
    setView('home');
  };
  const [profileActiveSection, setProfileActiveSection] = useState<'dashboard' | 'orders' | 'addresses' | 'wishlist' | 'personal'>('dashboard');
  const [showCheckoutInitially, setShowCheckoutInitially] = useState(false);

  // Guard view navigation for unauthenticated users on protected pages only
  useEffect(() => {
    const protectedViews: View[] = ['profile', 'orders'];
    if (!currentUser && protectedViews.includes(view)) {
      setView('login');
    }
  }, [currentUser, view]);

  const handleLogout = () => {
    try {
      googleLogout();
    } catch {
      // Ignore if GSI script hasn't loaded yet
    }
    sessionStorage.removeItem('currentView');
    sessionStorage.removeItem('currentUser');
    sessionStorage.removeItem('isAdminLoggedIn');
    setCurrentUser(null);
    setIsAdminLoggedIn(false);
    setView('login');
  };

  const navigateTo = (newView: View) => {
    setShowCheckoutInitially(false);
    if (newView === 'orders') {
      setProfileActiveSection('orders');
      setView('profile');
    } else if (newView === 'favorites') {
      setProfileActiveSection('wishlist');
      setView('profile');
    } else if (newView === 'profile') {
      setProfileActiveSection('dashboard');
      setView('profile');
    } else if (newView === 'addresses' as View) {
      setProfileActiveSection('addresses');
      setView('profile');
    } else {
      if (newView === 'products') {
        setSelectedCategory('All Categories');
      }
      setView(newView);
    }
  };

  const [notification, setNotification] = useState<{message: string, type: 'success' | 'info'} | null>(null);
  const [selectedCategory, setSelectedCategory] = useState<string>('All Categories');

  const navigateToCategory = (category: string) => {
    setSelectedCategory(category);
    setView('products');
  };

  const showNotification = (message: string, type: 'success' | 'info' = 'success') => {
    setNotification({ message, type });
    setTimeout(() => setNotification(null), 3000);
  };

  const addToCart = (product: Product, quantityToAdd: number = 1) => {
    setCart(prev => {
      const exists = prev.find(item => item.id === product.id);
      if (exists) {
        showNotification(`Updated ${product.name} quantity in cart`, 'success');
        return prev.map(item => item.id === product.id ? { ...item, quantity: item.quantity + quantityToAdd } : item);
      }
      showNotification(`Added ${product.name} to cart`);
      return [...prev, { ...product, quantity: quantityToAdd }];
    });
  };

  const removeFromCart = (productId: number) => {
    setCart(prev => prev.filter(item => item.id !== productId));
  };

  const updateCartQuantity = (productId: number, delta: number) => {
    setCart(prev => prev.map(item => {
      if (item.id === productId) {
        return { ...item, quantity: Math.max(1, item.quantity + delta) };
      }
      return item;
    }));
  };

  const toggleFavorite = (product: Product) => {
    setFavorites(prev => {
      const exists = prev.find(item => item.id === product.id);
      if (exists) {
        showNotification(`Removed ${product.name} from favorites`, 'info');
        return prev.filter(item => item.id !== product.id);
      }
      showNotification(`Added ${product.name} to favorites`);
      return [...prev, product];
    });
  };

  const buyNow = (product: Product, quantity: number = 1) => {
    if (!currentUser) {
      showNotification("Please log in to proceed to checkout.", "info");
      setView('login');
      return;
    }
    setBuyNowItem({ ...product, quantity });
    setShowCheckoutInitially(true);
    setView('cart');
  };

  const mapApiOrder = (o: ApiOrderDto): Order => ({
    id: o.id.toString(),
    date: o.orderDate,
    total: o.totalAmount,
    status: o.status === 'PENDING' ? 'Pending' : o.status === 'SHIPPED' ? 'Processing' : o.status === 'DELIVERED' ? 'Delivered' : 'Cancelled',
    paymentMethod: o.paymentMethod || 'Cash on Delivery',
    customerName: o.userEmail,
    items: Array.isArray(o.items)
      ? o.items.map((item) => ({
          id: item.productId,
          name: item.productName,
          price: `₹${item.price}`,
          img: item.productImageUrl ? item.productImageUrl.split(',')[0].trim() : 'https://images.unsplash.com/photo-1557862921-37829c790f19?w=150'
        }))
      : []
  });

  const fetchUserOrders = async (silent: boolean = false) => {
    if (!currentUser?.token) return;
    if (!silent) {
      setOrdersLoading(true);
    }
    try {
      const response = await api.get<ApiOrderDto[]>('/user/orders', {
        headers: { Authorization: `Bearer ${currentUser.token}` }
      });
      const mapped = Array.isArray(response.data) ? response.data.map(mapApiOrder) : [];
      setOrders(mapped);
    } catch (err) {
      console.error("Failed to fetch user orders:", err);
    } finally {
      if (!silent) {
        setOrdersLoading(false);
      }
    }
  };

  // Do not fetch orders on every login/home render (can be slow on cold starts).
  // Fetch orders only when the user is actually viewing orders.
  useEffect(() => {
    if (currentUser?.token && view === 'profile' && profileActiveSection === 'orders') {
      fetchUserOrders();
    }
  }, [currentUser, view, profileActiveSection]);


  const handleCheckout = async (shippingDetails: CheckoutShippingDetails) => {
    if (isPlacingOrderRef.current) return;

    if (!currentUser?.token) {
      showNotification('Please log in to place your order.', 'info');
      setView('login');
      return;
    }

    const itemsToOrder = buyNowItem ? [buyNowItem] : cart;
    if (itemsToOrder.length === 0) {
      showNotification('Your cart is empty.', 'info');
      return;
    }

    if (!checkoutOrderKeyRef.current) {
      checkoutOrderKeyRef.current =
        typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function'
          ? crypto.randomUUID()
          : `ord-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
    }

    isPlacingOrderRef.current = true;
    setIsPlacingOrder(true);

    try {
      // Single atomic backend order request with items & idempotency key
      const orderResponse = await api.post<ApiOrderDto>('/user/orders', {
        shippingAddress: shippingDetails.shippingAddress,
        city: shippingDetails.city,
        state: shippingDetails.state,
        postalCode: shippingDetails.postalCode,
        country: shippingDetails.country,
        phoneNumber: shippingDetails.phoneNumber,
        clientOrderKey: checkoutOrderKeyRef.current,
        items: itemsToOrder.map((item) => ({
          productId: item.id,
          quantity: Math.max(1, Number(item.quantity) || 1)
        }))
      }, {
        headers: { Authorization: `Bearer ${currentUser.token}` },
        timeout: 45000
      });

      checkoutOrderKeyRef.current = null;

      // Clear placed items
      if (buyNowItem) {
        setBuyNowItem(null);
      } else {
        setCart([]);
      }

      if (orderResponse.data && orderResponse.data.id) {
        const createdOrder = mapApiOrder(orderResponse.data);
        setOrders((prev) => [createdOrder, ...prev.filter((o) => o.id !== createdOrder.id)]);
      }

      setView('orders');
      showNotification('Order placed successfully!', 'success');

      // Refresh full order list silently in background (non-fatal)
      fetchUserOrders(true);
    } catch (err: unknown) {
      console.error("Order placement failed", err);
      const axiosErr = err as { response?: { status?: number; data?: ApiErrorPayload } };
      const status = axiosErr?.response?.status;
      if (status === 401) {
        checkoutOrderKeyRef.current = null;
        showNotification('Your session expired. Please log in again.', 'info');
        setView('login');
        return;
      }

      const data = axiosErr?.response?.data;
      const validationMsg = data?.validationErrors
        ? Object.values(data.validationErrors).find((msg): msg is string => typeof msg === 'string')
        : null;
      const apiMessage =
        typeof data?.message === 'string' && data.message.trim()
          ? data.message
          : validationMsg;

      // Rotate key after definitive server rejection (e.g., stock/validation), keep on network timeout for safe retry
      if (axiosErr?.response) {
        checkoutOrderKeyRef.current = null;
      }

      showNotification(apiMessage || 'Failed to place order. Please try again.', 'info');
    } finally {
      isPlacingOrderRef.current = false;
      setIsPlacingOrder(false);
    }
  };

  const handleCancelOrder = async (orderId: string) => {
    const confirmed = await showConfirm('Are you sure you want to cancel this order?');
    if (confirmed && currentUser?.token) {
      try {
        await api.put(`/user/orders/${orderId}/cancel`, {}, {
          headers: { Authorization: `Bearer ${currentUser.token}` }
        });
        await fetchUserOrders();
        showNotification('Order cancelled successfully.');
      } catch (err) {
        console.error("Failed to cancel order", err);
        showNotification('Failed to cancel order.');
      }
    }
  };

  return (
    <div className="app-layout">
      {notification && (
        <div className={`notification-toast ${notification.type}`}>
          <div className="notification-content">
            {notification.type === 'success' ? (
              <svg viewBox="0 0 24 24" width="20" fill="none" stroke="currentColor" strokeWidth="2"><polyline points="20 6 9 17 4 12"/></svg>
            ) : (
              <svg viewBox="0 0 24 24" width="20" fill="none" stroke="currentColor" strokeWidth="2"><circle cx="12" cy="12" r="10"/><line x1="12" y1="16" x2="12" y2="12"/><line x1="12" y1="8" x2="12.01" y2="8"/></svg>
            )}
            <span>{notification.message}</span>
          </div>
        </div>
      )}
      {view !== 'admin' && (
        <Navbar 
          currentView={view} 
          onNavigate={navigateTo} 
          onLogout={handleLogout}
          isLoggedIn={Boolean(currentUser)}
          cartCount={cart.length}
          favoritesCount={favorites.length}
          currentUser={currentUser}
          isAdmin={isAdminLoggedIn}
        />
      )}
      <main className="main-content">
        {view === 'login' && (
          <LoginPage 
            onToggle={toggleToSignup} 
            onLogin={handleLoginSuccess} 
            onForgotPassword={() => setView('forgot-password')} 
            onAdminTrigger={() => setView('admin')}
          />
        )}
        {view === 'forgot-password' && (
          <ForgotPasswordPage onBackToLogin={() => setView('login')} />
        )}
        {view === 'signup' && (
          <SignupPage onToggle={toggleToLogin} onLogin={handleLoginSuccess} />
        )}
        {view === 'home' && (
          <HomePage 
            onNavigate={navigateTo}
            onNavigateToCategory={navigateToCategory}
          />
        )}
        {view === 'profile' && (
          <ProfilePage 
            currentUser={currentUser} 
            setCurrentUser={setCurrentUser} 
            orders={orders}
            onCancelOrder={handleCancelOrder}
            ordersLoading={ordersLoading}
            favorites={favorites}
            toggleFavorite={toggleFavorite}
            addToCart={addToCart}
            onLogout={handleLogout}
            onNavigate={navigateTo}
            activeSection={profileActiveSection}
            setActiveSection={setProfileActiveSection}
          />
        )}
        {view === 'products' && (
          <ProductsPage 
            addToCart={addToCart} 
            toggleFavorite={toggleFavorite}
            buyNow={buyNow}
            favorites={favorites}
            onSelectProduct={(id) => {
              setSelectedProductId(id);
              setView('product-detail');
            }}
            products={products}
            initialCategory={selectedCategory}
            onCategoryChange={setSelectedCategory}
            isLoading={productsLoading}
            error={productsError}
            onRetry={() => fetchProducts(false)}
          />
        )}
        {view === 'product-detail' && selectedProductId !== null && (
          <ProductDetailPage 
            productId={selectedProductId}
            onBack={() => setView('products')}
            onNavigate={navigateTo}
            addToCart={addToCart}
            toggleFavorite={toggleFavorite}
            buyNow={buyNow}
            favorites={favorites}
            onSelectProduct={(id) => {
              setSelectedProductId(id);
            }}
            products={products}
            currentUser={currentUser}
            isLoading={productsLoading}
          />
        )}

        {view === 'admin' && (
          !isAdminLoggedIn ? (
            <AdminLoginPage 
              onLogin={(user) => {
                setCurrentUser(user);
                setIsAdminLoggedIn(true);
              }} 
              onCancel={() => setView('login')} 
            />
          ) : (
            <AdminPage 
              products={products}
              setProducts={setProducts}
              currentUser={currentUser}
              onBack={() => {
                handleLogout();
                fetchProducts(false);
              }}
            />
          )
        )}

        {view === 'services' && (
          <ServicesPage />
        )}
        {view === 'about' && (
          <AboutPage onNavigate={navigateTo} />
        )}
        {view === 'cart' && (
          <CartPage 
            cartItems={buyNowItem ? [buyNowItem] : cart} 
            removeFromCart={buyNowItem ? () => setBuyNowItem(null) : removeFromCart} 
            updateCartQuantity={buyNowItem ? (_id, delta) => setBuyNowItem(prev => prev ? { ...prev, quantity: Math.max(1, prev.quantity + delta) } : null) : updateCartQuantity}
            onCheckout={handleCheckout} 
            onBack={() => setView('home')}
            currentUser={currentUser}
            setCurrentUser={setCurrentUser}
            showCheckoutInitially={showCheckoutInitially}
            onBackToCart={() => setBuyNowItem(null)}
            isPlacingOrder={isPlacingOrder}
          />
        )}
        {view === 'favorites' && (
          <FavoritesPage 
            favorites={favorites} 
            toggleFavorite={toggleFavorite}
            addToCart={addToCart}
          />
        )}
        {view === 'contact' && (
          <ContactPage />
        )}
        {view === 'orders' && (
          <MyOrdersPage orders={orders} onCancelOrder={handleCancelOrder} isLoading={ordersLoading} />
        )}
      </main>
    </div>

  )
}


export default App
